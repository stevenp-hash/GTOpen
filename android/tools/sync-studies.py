"""Publish validated campaign snapshots to a dedicated private data checkout."""
import argparse
import datetime as dt
import gzip
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import sqlite3
import struct
import subprocess as sp
import sys
import tempfile
import time
import zipfile
from contextlib import closing
from private_repository import Repository, require, git, FLAGS

TOOLS=Path(__file__).resolve().parent
CORE='org.gtopen.coach.core.'
THREE=runpy.run_path(str(TOOLS/'solve-campaign.py'))['three_boards']
# The finished online model and the offline pack are always released together.
# Interim pages share a model across all positions using its range profile.


def iso():
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec='seconds')


def write(path,obj):
    path.parent.mkdir(parents=True,exist_ok=True)
    tmp=path.with_suffix('.tmp')
    tmp.write_text(json.dumps(obj,sort_keys=True,indent=2)+'\n',encoding='utf-8')
    tmp.replace(path)


def read(path):
    return json.loads(path.read_bytes())


def run(args,timeout=1200):
    p=sp.run(list(map(str,args)),capture_output=True,creationflags=FLAGS,timeout=timeout)
    if p.returncode:
        # This runner is only for local validators. The network client never logs credentials.
        msg=p.stderr.decode(errors='replace')[-900:]
        raise ValueError('Local check failed: '+msg)
    return p.stdout.decode('utf-8',errors='replace').strip()


def java(classes, tool, *args):
    return run(['java','-Xmx1152m','-XX:ActiveProcessorCount=2','-cp',classes,CORE+tool,*args])


def compile_tools(classes):
    core=TOOLS.parent/'src/main/java/org/gtopen/coach/core'
    sources=[TOOLS/(t+'.java') for t in ('PackTextures','PackThree','PublishStudies','PublishExpanded','PublishCheckpoint')]
    run(['javac','-encoding','UTF-8','--release','17','-d',classes,*core.glob('*.java'),*sources])


def copy_snapshot(src,dst):
    # Exporters replace the entire checkpoint by atomic rename. Never write to a live file.
    require(src.is_file() and not src.is_symlink(),'Expected a completed regular file')
    try:
        os.link(src,dst)
    except OSError:
        shutil.copyfile(src,dst)


def inspect_roots(path,name,depth,expected):
    root_file=path/(name+'.gtc.roots')
    roots=root_file.read_text('ascii').splitlines()
    require(len(roots)==len(set(roots)) and set(roots)==expected and roots,'Root sidecar mismatch')
    with gzip.open(path/(name+'.gtc'),'rb') as f:
        magic,d,n=struct.unpack('>III',f.read(12))
        require((magic,d,n)==(0x47544331,depth,len(roots)),'Root header mismatch')
        for b in roots:
            key=f.read(struct.unpack('>H',f.read(2))[0]).decode('ascii')
            iterations,gap=struct.unpack('>if',f.read(8))
            require(key==str(depth)+'\t'+b and iterations>0 and 0<=gap<=1,
                    'Invalid checkpoint convergence or order')


def wanted(n,old,total,final):
    return n>old and (final or n==total or n-old>=8)


def stage_heads(work,plan,report,progress,scratch,out,current,classes,final):
    old=progress.setdefault('heads',{})
    packs=progress.setdefault('packs',{})
    allowed=set(plan['boards'])
    timed=set(report.get('errors',{}))
    selected={}
    changed=False
    batches={True:[],False:[]}
    for name,depth,*_ in plan['models']:
        require(re.fullmatch('[a-z0-9-]{1,64}',name) and name.endswith('-'+str(depth)),'Bad study name')
        n=report['by_model'].get(name,0)
        before=old.get(name,0)
        complete=final or n+len(report.get('unconverged',{}).get(name,[]))==len(allowed)
        if name in timed or n<8: continue
        if not (wanted(n,before,len(allowed),complete) or (complete and packs.get(name,0)<n)):
            continue
        src=work/'models'/(name+'.gtc')
        side=src.with_suffix('.gtc.roots')
        rootlist=side.read_bytes()
        roots=set(rootlist.decode('ascii').splitlines())
        if len(roots)!=n:
            require(not final,'Stopped checkpoint does not match the final report')
            continue # A new solve was committed after the report.
        require(roots<=allowed and n>=before,'Unexpected heads-up roots')
        selected[name]=(depth,src,side,rootlist,roots)
        batches[complete].append(name)
    for full,names in batches.items():
        if not names: continue
        folder=scratch/('packs' if full else 'online-only')
        folder.mkdir()
        for name in names:
            depth,src,side,rootlist,roots=selected[name]
            copy_snapshot(src,folder/src.name)
            (folder/side.name).write_bytes(rootlist)
            require(side.read_bytes()==rootlist,'Checkpoint advanced while copying. Retry on next cycle.')
            inspect_roots(folder,name,depth,roots)
        # If both types are ready together the larger set is combined in one verified export.
    if not selected: return False
    full=bool(batches[True])
    folder=scratch/('packs' if full else 'online-only')
    if full and batches[False]:
        for f in (scratch/'online-only').iterdir(): f.rename(folder/f.name)
    java(classes,'PublishCheckpoint',folder,out,current,*([] if full else ['--online-only']))
    for name,values in selected.items():
        old[name]=len(values[-1])
        if full: packs[name]=old[name]
    return True


def check_three(src,flop):
    with zipfile.ZipFile(src) as archive:
        require(all(item.file_size<=2<<20 for item in archive.infolist()),'Oversize three-player sample')
        rows=archive.read('decisions.tsv').decode('ascii').splitlines()
        missing=set(archive.read('skipped.txt').decode('ascii').splitlines())
    expected=set(THREE(flop))
    require(missing<=expected,'Unrecognised skipped board')
    seen={}
    for row in rows:
        f=row.split('\t')
        require(len(f)==8 and f[0] in expected-missing and 0<=float(f[7])<=1 and
                int(f[6])>0 and 0<float(f[3])<=20,'Invalid three-seat solve')
        seen[f[0]]=seen.get(f[0],0)+1
    require(set(seen)==expected-missing and seen and all(k==12 for k in seen.values()),
            'Missing three-seat decision')
    return len(seen)


def stage_three(work,plan,report,progress,scratch,out,classes,final):
    n=report['three_way_flops']
    prior=progress.get('three',0)
    if n<=prior or (n<144 and not final): return False
    samples=scratch/'samples'
    samples.mkdir()
    # The files are immutable once the worker renames each finished ZIP.
    names=[b for b in plan['boards'] if (work/'three'/(b+'.zip')).is_file()]
    require(len(names)>=n,'Missing three-way files')
    boards=0
    for flop in names:
        require(re.fullmatch(r'([2-9TJQKA][cdhs]){3}',flop),'Bad flop name')
        dst=samples/(flop+'.zip')
        copy_snapshot(work/'three'/dst.name,dst)
        boards+=check_three(dst,flop)
    table=scratch/'three.tsv'
    java(classes,'PackThree',samples,table)
    require(boards>=progress.get('three_boards',0) and table.stat().st_size<=8<<20,
            'Inconsistent three-way coverage')
    data=gzip.compress(table.read_bytes(),compresslevel=6,mtime=0)
    digest=hashlib.sha256(data).hexdigest()
    dest=out/'three'
    dest.mkdir()
    (dest/(digest+'.gz')).write_bytes(data)
    (dest/'index.tsv').write_bytes(f'{len(names)}\t{boards}\t{len(data)}\t{digest}\n'.encode())
    progress.update(three=len(names),three_boards=boards)
    return True


def stage_extra(work,progress,out,current,classes):
    folder=work/'expanded'
    db=folder/'expanded.sqlite'
    if not db.is_file(): return False
    with closing(sqlite3.connect(db.as_uri()+'?mode=ro',uri=True,timeout=4)) as conn:
        n=conn.execute('SELECT COUNT(*) FROM results WHERE gap BETWEEN 0 AND 1').fetchone()[0]
    if n<=progress.get('expanded',0): return False
    result=run([sys.executable,TOOLS/'stage_expanded.py','--folder',folder,'--output',out,
                '--current',current,'--classes',classes])
    summary=json.loads(result.splitlines()[-1])
    require(summary['saved']>=n and summary['pages']>=progress.get('pages',0),'Expanded coverage regressed')
    if not summary['changed']: return False
    progress.update(expanded=summary['saved'],pages=summary['pages'],scenarios=summary['scenarios'])
    return True

def result_counts(progress):
    return dict(heads_up_roots=sum(progress.get('heads',{}).values()),
                offline_roots=sum(progress.get('packs',{}).values()),
                three_way_flops=progress.get('three',0),expanded_saved=progress.get('expanded',0),
                expanded_pages=progress.get('pages',0))


def status(state,phase,**kwargs):
    write(state/'status.json',dict(state=phase,updated=iso(),pid=os.getpid(),**kwargs))


def cycle(work,state,repo,classes,dry=False):
    report=read(work/'status.json')
    ext=read(work/'expanded/status.json') if (work/'expanded/status.json').exists() else {}
    plan=read(work/'plan.json')
    require(len(set(plan['boards']))==len(plan['boards']) and len(plan['models'])==70,
            'Unexpected campaign layout')
    final=report['state'].startswith('exported') or report['state']=='stopped'
    done=final and (not ext or ext.get('state') in
            ('exported','incomplete base run','stopped before expansion','no remaining solve time','failed'))
    require(shutil.disk_usage(state).free>10*1024**3,'Low disk space. Holding private sync.')
    head=repo.base() if dry else repo.pull()
    checkpoint=repo.path/'sync/progress.json'
    progress=read(checkpoint) if checkpoint.exists() else {}
    key=hashlib.sha256(json.dumps([plan['boards'],plan['models'],plan['start']]).encode()).hexdigest()
    require(progress.get('campaign',key)==key,'Another campaign owns this release')
    progress['campaign']=key
    status(state,'checking',head=head,**result_counts(progress))
    with tempfile.TemporaryDirectory(dir=state) as d:
        scratch=Path(d)
        stage=scratch/'stage'
        stage.mkdir()
        heads=stage_heads(work,plan,report,progress,scratch,stage,repo.path,classes,final)
        three=stage_three(work,plan,report,progress,scratch,stage,classes,final)
        expanded=stage_extra(work,progress,stage,repo.path,classes)
        if heads or three or expanded:
            progress['updated']=iso()
            write(stage/'sync/progress.json',progress)
            size=sum(f.stat().st_size for f in stage.rglob('*') if f.is_file())
            require(size < 1400*1024**2,'Release too large for a safe Git push')
            if dry:
                print('Dry run',size,result_counts(progress))
            else:
                if (state/'STOP').exists(): return True
                status(state,'uploading',previous=head,bytes=size,**result_counts(progress))
                head=repo.publish(stage,head)
                require(read(checkpoint)==progress,'Server receipt mismatch')
                write(state/'last-upload.json',dict(commit=head,bytes=size,**progress))
                print(iso(),head,size,result_counts(progress),flush=True)
        if not dry:
            status(state,('finished with gaps' if report.get('errors') or ext.get('state')=='failed' else 'finished')
                   if done else 'watching',head=head,primary=report['state'],extension=ext.get('state'),
                   published=progress.get('updated'),**result_counts(progress))
    return done


def watch(args):
    work=args.work.resolve()
    state=(args.state or work/'publisher').resolve()
    state.mkdir(exist_ok=True,parents=True)
    with (state/'sync.lock').open('a+b') as lock:
        if os.name=='nt':
            import msvcrt
            lock.seek(0)
            msvcrt.locking(lock.fileno(),msvcrt.LK_NBLCK,1)
        else:
            import fcntl
            fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        if (state/'STOP').exists():
            status(state,'stopped')
            return
        classes=state/'classes'
        compile_tools(classes)
        source=Repository(args.source,args.repo,args.id)
        source.base()
        if args.dry_run:
            cycle(work,state,source,classes,True)
            return
        local=state/'database'
        if not local.exists():
            source.verify()
            # Keep temporary objects and the growing history in the campaign directory.
            git(state,'clone','--no-hardlinks','--single-branch','--branch','main',str(source.path),str(local))
            git(local,'remote','set-url','origin',source.url)
        repo=Repository(local,args.repo,args.id)
        retries=0
        # Allow the campaign's final export and delayed network retries, never more solving.
        limit=read(work/'plan.json')['deadline']+24*3600
        while not (state/'STOP').exists():
            started=time.time()
            try:
                if cycle(work,state,repo,classes) or args.once: return
                delay=args.interval
                retries=0
            except Exception as exc:
                retries+=1
                msg=str(exc)[:950] if isinstance(exc,(ValueError,RuntimeError)) else type(exc).__name__
                print(iso(),'Retry',retries,msg,flush=True)
                status(state,'retrying',error=msg,retries=retries)
                if args.once: raise
                delay=min(900,60*2**min(retries-1,4))
            if time.time()>limit:
                status(state,'review required',reason='Automatic retry window ended')
                return
            wake=max(time.time()+15,started+delay)
            while time.time()<wake and not (state/'STOP').exists():
                if (state/'CHECK').exists():
                    (state/'CHECK').unlink()
                    break
                time.sleep(min(5,max(0,wake-time.time())))
        status(state,'stopped')


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ['work','source']:
        parser.add_argument('--'+name,type=Path,required=True)
    parser.add_argument('--state',type=Path)
    parser.add_argument('--repo',required=True)
    parser.add_argument('--id',type=int,required=True)
    parser.add_argument('--interval',type=int,default=600)
    parser.add_argument('--dry-run',action='store_true')
    parser.add_argument('--once',action='store_true')
    args=parser.parse_args()
    require(60<=args.interval<=3600,'Choose a 60 to 3600 second interval')
    watch(args)
