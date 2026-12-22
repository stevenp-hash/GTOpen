"""Expand study coverage after the primary queue has exported, within its original time limit."""
import argparse
import datetime as dt
import json
import os
from pathlib import Path
import random
import runpy
import shutil
import sqlite3
import subprocess as sp
import sys
import time
import zipfile
import zlib

HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[1]
sys.path.insert(0,str(HERE/'opencl'))
import numpy as np
from menu_gpu import Menu,Engine,DECK
from three_gpu import RANGES
BASE=runpy.run_path(str(HERE/'build-packs.py'))
WASM=ROOT/'target/android/wasm32-wasip1/release/examples'
CORE='org.gtopen.coach.core.'
FLAGS=sp.BELOW_NORMAL_PRIORITY_CLASS if os.name=='nt' else 0


def scenarios():
    # Postflop order. Blinds paid by active players are already in their bet.
    names={'late-bb':('BTN','BB'),'early-bb':('UTG','BB'),'blinds':('SB','BB'),
           'early-sb':('UTG','SB'),'late-sb':('BTN','SB'),
           'early-field':('UTG','BTN'),'late-field':('CO','BTN')}
    tight='TT+,AKs,AQs,AKo'
    cold='77-QQ,AQs,AJs,KQs,QJs,T9s,AKo:0.25'
    late='44,77,99,JJ,AKs,AJs,KJs,KTs,QJs,JTs,T9s,98s,A5s'
    flats='55,88,TT,AQs,KQs,QJs,JTs,87s,A5s'
    defend=RANGES[1]
    # First three entries single-raised, last a blind squeeze after a BTN flat.
    for depth in (20,30,12,50,8,100):
        def spec(title,seats,paid,pot,ranges):
            return dict(title=f'{depth} BB · {title}',seats=seats,pot=round(pot,4),
                        behind=round(depth-paid,4),ranges=ranges,bets='33,50,75,125',raises='2.5x')
        yield spec('BTN opens, SB and BB call',['SB','BB','BTN'],2.2,7.6,RANGES)
        yield spec('CO opens, BTN and BB call',['BB','CO','BTN'],2.2,8.1,[defend,late,flats])
        yield spec('UTG opens, BTN and BB call',['BB','UTG','BTN'],2.2,8.1,[defend,tight,cold])
        to=4.4 if depth==8 else 7.5
        yield spec(f'CO opens, BTN calls, BB squeezes to {to} BB, both call',
                   ['BB','CO','BTN'],to,3*to+1.5,[tight,cold,flats])
        for key,(a,b) in names.items():
            dead,to,single,three=BASE['PROFILES'][key]
            seats=[a,b] if key.endswith('field') or key=='blinds' else [b,a]
            yield spec(f'{a} opens, {b} calls',seats,2.2,4.4+dead,single)
            if depth==8:
                to=4.4
            yield spec(f'{a} opens, {b} 3-bets to {to} BB, {a} calls',seats,to,2*to+dead,three)


def boards(flop):
    rng=random.Random('extended:'+flop)
    turn,river=rng.sample([c for c in DECK if c not in (flop[:2],flop[2:4],flop[4:])],2)
    return flop,flop+turn,flop+turn+river


def invoke(folder,*args):
    sp.run(['node','--no-warnings',str(folder/'solve-textures.mjs'),str(folder/'android_menu.wasm'),
            str(folder),*map(str,args)],check=True,creationflags=FLAGS,timeout=150)


def prepare(folder,wasm,plans):
    folder.mkdir(parents=True,exist_ok=True)
    encoded=json.dumps(plans,ensure_ascii=False).encode()
    if (folder/'plans.json').exists() and (folder/'plans.json').read_bytes()!=encoded:
        raise ValueError('Different menu plan. Use a fresh output folder.')
    (folder/'plans.json').write_bytes(encoded)
    for f in (HERE/'solve-textures.mjs',wasm/'android_menu.wasm'):
        if not (folder/f.name).exists():
            shutil.copyfile(f,folder/f.name)
    if not (folder/'trees.json').is_file():
        invoke(folder,'layout',0,0)
    core=HERE.parent/'src/main/java/org/gtopen/coach/core'
    sp.run(['javac','--release','17','-encoding','UTF-8','-d',str(folder/'classes'),
           *map(str,core.glob('*.java')),str(HERE/'ExpandedLabels.java')],check=True,creationflags=FLAGS)
    layouts=json.loads((folder/'trees.json').read_bytes())
    return [Menu(s,l) for s,l in zip(plans,layouts,strict=True)]


def status(folder,state,**values):
    path=folder/'status.new'
    path.write_text(json.dumps(dict(state=state,pid=os.getpid(),updated=iso(time.time()),**values),indent=2))
    for attempt in range(8):
        try:
            path.replace(folder/'status.json')
            return
        except PermissionError:
            if attempt==7:
                raise
            time.sleep(0.1)


def iso(seconds):
    return dt.datetime.fromtimestamp(seconds,dt.timezone.utc).isoformat(timespec='seconds')


def classifier(folder):
    return sp.Popen(['java','-Xmx192m','-XX:ActiveProcessorCount=1','-cp',str(folder/'classes'),
                    CORE+'ExpandedLabels'],stdin=sp.PIPE,stdout=sp.PIPE,encoding='utf-8',creationflags=FLAGS)


def group_result(process,board,menu,combos,data):
    hands=''.join(DECK[a]+DECK[b] for seat in combos for a,b,w in seat)
    process.stdin.write(board+'\t'+hands+'\n')
    process.stdin.flush()
    texture,*labels=process.stdout.readline().rstrip('\r\n').split('\t')
    if not texture or len(labels)*4!=len(hands):
        raise ValueError('Board classifier failed')
    classes=['*']+sorted(set(labels))
    # Each column corresponds to an edge in the GTOpen tree. Values are
    # unnormalised action masses so later boards can be merged losslessly.
    sums=np.zeros((len(classes),menu.size),dtype='<f8')
    onehot=np.eye(len(classes))[[classes.index(c) for c in labels]]
    onehot[:,0]=1
    groups=np.split(onehot,np.cumsum(list(map(len,combos)))[:-1])
    initial=data[0][-2].sum()
    if initial<=0:
        raise ValueError('No compatible hand triples')
    for (i,(p,ids,_,_,_)),(_,_,_,_,w,sigma) in zip(menu.decisions.items(),data,strict=True):
        if w.sum()>initial*1e-6:
            sums[:,ids]=groups[p].T @ (sigma.T*w[:,None])
    if not np.isfinite(sums).all() or sums.min()<0:
        raise ValueError('Bad mix')
    return texture,classes,sums


def open_db(folder):
    db=sqlite3.connect(folder/'expanded.sqlite')
    db.execute('PRAGMA journal_mode=WAL')
    db.executescript("""
    CREATE TABLE IF NOT EXISTS results(
      model INTEGER, board TEXT, gap REAL, iterations INTEGER, PRIMARY KEY(model,board));
    CREATE TABLE IF NOT EXISTS pages(
      model INTEGER, street INTEGER, texture TEXT, example TEXT, n INTEGER, maxgap REAL,
      classes TEXT, weights BLOB, PRIMARY KEY(model,street,texture));
    """)
    return db


def save(db,k,board,gap,iters,page):
    with db:
        if not db.execute('INSERT OR IGNORE INTO results VALUES(?,?,?,?)',(k,board,gap,iters)).rowcount:
            return
        if gap>1:
            return
        texture,classes,sums=page
        key=(k,len(board)//2,texture)
        old=db.execute('SELECT example,n,maxgap,classes,weights FROM pages WHERE model=? AND street=? AND texture=?',key).fetchone()
        example,n=board,1
        if old:
            example,count,prior,names,weights=old
            n=count+1
            gap=max(prior,gap)
            prev=names.split('\t')
            union=sorted(set(prev+classes))
            merged=np.zeros((len(union),sums.shape[1]),dtype='<f8')
            merged[[union.index(c) for c in prev]]=np.frombuffer(zlib.decompress(weights),'<f8').reshape(len(prev),-1)
            merged[[union.index(c) for c in classes]]+=sums
            classes,sums=union,merged
        db.execute('INSERT OR REPLACE INTO pages VALUES(?,?,?,?,?,?,?,?)',
                   (*key,example,n,gap,'\t'.join(classes),zlib.compress(sums.tobytes(),2)))


def table(menu,names,weights):
    groups=names.split('\t')
    values=np.frombuffer(zlib.decompress(weights),'<f8').reshape(len(groups),menu.size)
    lines=[]
    for p,ids,hist,pot,actions in menu.decisions.values():
        mass=values[:,ids]
        if not mass[0].sum():
            continue
        for label,row in zip(groups,mass):
            if row.sum()<1e-8:
                continue
            exact=row*(1000/row.sum())
            probs=np.floor(exact).astype(int)
            probs[np.argsort(probs-exact)[:1000-probs.sum()]]+=1
            if probs.sum()!=1000:
                raise ValueError('Bad rounding')
            lines.append('\t'.join([menu.spec['seats'][p],hist,f'{pot:.3f}','|'.join(actions),
                                    label,'|'.join(map(str,probs))]))
    if not lines:
        raise ValueError('Empty decision page')
    return ('\n'.join(lines)+'\n').encode()


def export(db,menus,target,only=None):
    target.parent.mkdir(parents=True,exist_ok=True)
    tmp=target.with_suffix('.part')
    index=[]
    with zipfile.ZipFile(tmp,'w',zipfile.ZIP_DEFLATED,compresslevel=4) as z:
        query='SELECT * FROM pages '+('WHERE model=? ' if only is not None else '')+'ORDER BY model,street,texture'
        for k,street,texture,board,count,gap,names,weights in db.execute(query,() if only is None else (only,)):
            i=len(index)+1
            index.append('\t'.join(map(str,[i,menus[k].spec['title'],street,texture,board,count,f'{gap:.7f}'])))
            z.writestr(f'{i}.tsv',table(menus[k],names,weights))
        if not index:
            raise ValueError('No converged boards')
        z.writestr('index.tsv','\n'.join(index)+'\n')
    tmp.replace(target)
    return len(index)


def check_reference(folder,k,board,gap,data):
    with (folder/'policy.bin').open('wb') as f:
        for *_,mix in data:
            f.write(mix.astype('<f4',copy=False).tobytes())
    invoke(folder,'verify',k,board)
    ref=float((folder/'gap.txt').read_text())
    if not abs(ref-gap)<0.001:
        raise ValueError(f'Disagrees with GTOpen on {board}: {gap} vs {ref}')
    return ref


def gate(work):
    plan=json.loads((work/'plan.json').read_bytes())
    deadline=min(plan['deadline'],plan['start']+86400)
    report=json.loads((work/'status.json').read_bytes())
    if report['deadline']!=iso(deadline):
        raise ValueError('Unexpected primary deadline')
    target=len(plan['boards'])*len(plan['models'])
    done=report['heads_up_roots']+sum(map(len,report.get('unconverged',{}).values()))
    ready=(report['state']=='exported' and not report.get('errors') and done==target
           and report['three_way_flops']==len(plan['boards']) and (work/'release/index.tsv').is_file()
           and (work/'release/three.tsv').is_file())
    return deadline,ready,report['state'],plan['boards']


def wait_for_primary(work,folder):
    while True:
        deadline,ready,state,flops=gate(work)
        if (work/'STOP').exists() or (folder/'STOP').exists() or state=='stopped':
            status(folder,'stopped before expansion',deadline=iso(deadline))
            return None
        if time.time()>=deadline-60:
            status(folder,'no remaining solve time',deadline=iso(deadline))
            return None
        if ready:
            return deadline,flops
        if state.startswith('exported'):
            status(folder,'incomplete base run',deadline=iso(deadline))
            return None
        status(folder,'waiting for completed base export',deadline=iso(deadline),base=state)
        time.sleep(min(45,max(1,deadline-time.time()-60)))


def solve(folder,menus,flops,end,device,work=None,reference=False):
    engine=Engine(device)
    db=open_db(folder)
    process=classifier(folder)
    existing=set(db.execute('SELECT model,board FROM results'))
    failed=db.execute('SELECT count(*) FROM results WHERE gap>1').fetchone()[0]
    count=len(existing)
    checks=0
    checkpoint=0
    try:
        for flop in flops:
            for k,m in enumerate(menus):
                for board in boards(flop):
                    if (k,board) in existing:
                        continue
                    if ((folder/'STOP').exists() or (work and (work/'STOP').exists()) or
                            time.time()>=end-5 or shutil.disk_usage(folder).free<8*1024**3):
                        return
                    try:
                        gap,iters,hands,data=engine.solve(m,board,deadline=end-2)
                    except TimeoutError:
                        return
                    if reference and (len(board)==10 or k<=1):
                        check_reference(folder,k,board,gap,data)
                        checks+=1
                    if gap>1:
                        failed+=1
                        page=None
                    else:
                        page=group_result(process,board,m,hands,data)
                    save(db,k,board,gap,iters,page)
                    count+=1
                    if time.time()-checkpoint>10:
                        checkpoint=time.time()
                        status(folder,'solving',deadline=iso(end),saved=count-failed,skipped=failed,
                               scenarios=len(menus),device=device,current=m.spec['title'])
    finally:
        process.stdin.close()
        process.wait(timeout=12)
        db.close()
        print('Saved',count-failed,'skipped',failed,'independent reference checks',checks,flush=True)


def run(args,folder):
    plans=list(scenarios())
    if args.sample:
        # Selected examples only. The timed queue has 108 scenarios.
        plans=[plans[i] for i in (0,4,1,2,3,5,8,14,20,41,60,74)]
    menus=prepare(folder,args.wasm,plans)
    if args.sample:
        solve(folder,menus,BASE['BOARDS'][:2],time.time()+240,args.device,reference=True)
        db=open_db(folder)
        pages=export(db,menus,args.sample)
        status(folder,'sample exported',pages=pages,scenarios=len(menus))
        print(pages,'pages',args.sample.stat().st_size,'bytes')
        db.close()
        return
    primary=wait_for_primary(args.work,folder)
    if primary is None:
        return
    end,flops=primary
    if os.name=='nt':
        import ctypes
        ctypes.windll.kernel32.SetThreadExecutionState(0x80000001)
    try:
        # Keep each completed board as an atomic SQLite checkpoint.
        solve(folder,menus,flops,end,args.device,args.work)
        db=open_db(folder)
        total=db.execute('SELECT count(*) FROM results WHERE gap<=1').fetchone()[0]
        missed=db.execute('SELECT count(*) FROM results WHERE gap>1').fetchone()[0]
        status(folder,'exporting',deadline=iso(end),saved=total,skipped=missed)
        pages=0
        for k, in db.execute('SELECT DISTINCT model FROM pages ORDER BY model').fetchall():
            pages+=export(db,menus,folder/'release'/f'study-{k+1:03}.zip',only=k)
        db.close()
        status(folder,'exported',deadline=iso(end),saved=total,skipped=missed,pages=pages)
    finally:
        if os.name=='nt':
            ctypes.windll.kernel32.SetThreadExecutionState(0x80000000)


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--work',type=Path,required=True,help='Primary campaign folder or separate sample scratch directory')
    parser.add_argument('--wasm',type=Path,default=WASM)
    parser.add_argument('--device',required=True)
    parser.add_argument('--sample',type=Path,help='Build a small Android example archive in an isolated sample folder')
    args=parser.parse_args()
    folder=args.work.resolve()/('example-trees' if args.sample else 'expanded')
    folder.mkdir(parents=True,exist_ok=True)
    with (folder/'queue.lock').open('a+b') as lock:
        if os.name=='nt':
            import msvcrt
            lock.seek(0)
            msvcrt.locking(lock.fileno(),msvcrt.LK_NBLCK,1)
        else:
            import fcntl
            fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        try:
            run(args,folder)
        except Exception as error:
            status(folder,'failed',error=str(error))
            raise
