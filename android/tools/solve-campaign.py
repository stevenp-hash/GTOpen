"""Local bounded GTOpen computation. No network, model API or automatic publishing."""
import argparse
import concurrent.futures as futures
import ctypes
import datetime as dt
import hashlib
import itertools as it
import json
import os
from pathlib import Path
import random
import runpy
import shutil
import subprocess as sp
import sys
import tempfile
import threading
import time
import traceback
import zipfile

ROOT = Path(__file__).resolve().parents[2]
TOOLS = ROOT / 'android/tools'
GEN = runpy.run_path(str(TOOLS/'build-packs.py'))
CARDS = [r+s for r in '23456789TJQKA' for s in 'cdhs']
PERMS = list(it.permutations(range(4)))
MAIN = 'org.gtopen.coach.core.PackTextures'


def orbit(cards):
    return min(tuple(sorted((c//4*4+p[c%4] for c in cards), reverse=True)) for p in PERMS)


def flops():
    # Keep the original examples, then sample all remaining suit orbits without replacement.
    representatives = {orbit(c) for c in it.combinations(range(52),3)}
    original = list(GEN['BOARDS'])
    for b in original:
        representatives.remove(orbit([CARDS.index(b[i:i+2]) for i in range(0,6,2)]))
    more = [''.join(CARDS[c] for c in cs) for cs in sorted(representatives)]
    random.Random(84239).shuffle(more)
    assert len(original)+len(more)==1755
    return original+more


def three_boards(flop):
    rng=random.Random(flop)
    deck=[c for c in CARDS if c not in (flop[0:2],flop[2:4],flop[4:6])]
    yield flop
    for turn in rng.sample(deck,12):
        yield flop+turn
        for river in rng.sample([c for c in deck if c!=turn],3):
            yield flop+turn+river


def iso(seconds):
    return dt.datetime.fromtimestamp(seconds,dt.timezone.utc).isoformat(timespec='seconds')


def store(path,data):
    temp=path.with_suffix('.new')
    temp.write_text(json.dumps(data,indent=2),encoding='utf-8')
    for i in range(8):
        try:
            temp.replace(path)
            return
        except PermissionError:
            if i==7:
                raise
            time.sleep(0.1)


def staging(work,wasm,seed,hours,jobs):
    plan=work/'plan.json'
    if plan.exists():
        conf=json.loads(plan.read_text())
        for name,digest in conf['hashes'].items():
            if hashlib.sha256((work/name).read_bytes()).hexdigest()!=digest:
                raise RuntimeError('Campaign tools have changed')
        return conf
    for sub in ['models','three','logs','scratch','classes']:
        (work/sub).mkdir(exist_ok=True)
    files=['android_textures.wasm','android_three.wasm','solve-textures.mjs']
    for f in files:
        shutil.copyfile((wasm if f.endswith('wasm') else TOOLS)/f,work/f)
    core=ROOT/'android/src/main/java/org/gtopen/coach/core'
    sp.run(['javac','--release','17','-encoding','UTF-8','-d',str(work/'classes'),
            *map(str,sorted(core.glob('*.java'))),str(TOOLS/'PackTextures.java')],check=True)
    boards=flops()
    start=time.time()
    conf=dict(start=start,deadline=start+hours*3600,jobs=jobs,seed=str(seed.resolve()),
              boards=boards,models=[list(p) for p in GEN['plans']()],hashes={
                  f:hashlib.sha256((work/f).read_bytes()).hexdigest() for f in files},
              generator=hashlib.sha256((ROOT/'crates/solver/examples/android_textures.rs').read_bytes()).hexdigest())
    store(plan,conf)
    return conf


def solve(work,conf,three_device=None,heads_device=None,wasm=None):
    end=conf['deadline']
    jobs=conf['jobs']
    flags=sp.BELOW_NORMAL_PRIORITY_CLASS if os.name=='nt' else 0
    def execute(command,log,reserve=0):
        limit=end-time.time()-reserve
        if limit<1:
            raise TimeoutError('Solve window complete')
        with (work/'logs'/log).open('ab') as out:
            sp.run(command,creationflags=flags,check=True,stdout=out,stderr=sp.STDOUT,timeout=limit)

    node=['node','--no-warnings',str(work/'solve-textures.mjs')]
    java=['java','-Xmx768m','-XX:ActiveProcessorCount=1','-cp',str(work/'classes'),MAIN]
    models={p[0]:p for p in conf['models']}
    boards=conf['boards']
    def checkpoint(name):
        return work/'models'/(name+'.gtc')
    def completed(name):
        path=Path(str(checkpoint(name))+'.roots')
        return set(path.read_text().splitlines()) if path.exists() and checkpoint(name).exists() else set()
    done={name:completed(name) for name in models}
    passed={name:set() for name in models}
    three={p.stem for p in (work/'three').glob('*.zip')}
    started=sum(map(len,done.values()))
    active={}
    errors={}
    failed=set()
    tick=0
    gpu=None
    gpu_lock=threading.Lock()
    gpu_error=''
    heads=None
    heads_error=''
    verified=0
    if heads_device:
        try:
            sys.path.insert(0,str(TOOLS/'opencl'))
            from heads_gpu import HeadsGPU
            verifier=work/'verify-heads.wasm'
            if not verifier.is_file():
                shutil.copyfile(wasm/'android_textures.wasm',verifier)
            print('GPU verifier SHA256',hashlib.sha256(verifier.read_bytes()).hexdigest(),flush=True)
            heads=HeadsGPU(heads_device)
        except Exception as e:
            heads_error=str(e)
            traceback.print_exc()
    if three_device:
        try:
            sys.path.insert(0,str(TOOLS/'opencl'))
            from three_gpu import ThreeGPU
            from verify_three import verify
            gpu=ThreeGPU(three_device)
            refs=[work/'three'/(b+'.zip') for b in boards if b in three]
            verify(gpu,refs[:32])
        except Exception as e:
            gpu_error=str(e)
            gpu=None
            traceback.print_exc()

    def hu(name,todo):
        nonlocal heads,heads_error,verified
        _,depth,pot,paid,oop,ip=models[name]
        def merge(path):
            execute([*java,'--merge',str(checkpoint(name)),str(path)],name+'.log')
        if todo==GEN['BOARDS']:
            src=Path(conf['seed'])/(name+'-to-4.4' if depth==8 and paid==4.4 else name)
            recipe=src/'recipe.json'
            if recipe.is_file() and json.loads(recipe.read_text())==[models[name],todo,conf['generator']]:
                if all(GEN['valid'](src/'raw'/f'{depth}-{b}.raw',depth) for b in todo):
                    merge(src/'raw')
                    return completed(name)
        with tempfile.TemporaryDirectory(dir=work/'scratch') as tmp:
            temp=Path(tmp)
            valid=temp/'valid'
            valid.mkdir()
            missing=todo
            for iterations in (36,72,144):
                def run(exe,mode,subset):
                    execute([*node,str(exe),tmp,str(depth),str(iterations),
                             mode,str(pot),str(paid),oop,ip,*subset],name+'.log',10)
                pending=missing
                if heads is not None:
                    try:
                        run(verifier,'--ranges',missing)
                        while pending:
                            pair=pending[:2]
                            for board in pair:
                                with gpu_lock:
                                    if heads is None:
                                        raise RuntimeError('Heads-up backend stopped')
                                    if time.time()>=end-10:
                                        raise TimeoutError('Solve window complete')
                                    heads.solve(temp,board,pot,depth-paid,iterations)
                            # GTOpen imports both policies and computes unrestricted
                            # best responses on the CPU before generating GTX1.
                            run(verifier,'--verify-gpu',pair)
                            for board in pair:
                                for suffix in ('ranges','0.policy','1.policy'):
                                    (temp/f'{board}.{suffix}').unlink()
                            pending=pending[len(pair):]
                            with gpu_lock:
                                verified+=sum(GEN['valid'](temp/f'{depth}-{b}.raw',depth) for b in pair)
                    except (TimeoutError,sp.TimeoutExpired):
                        raise
                    except Exception as e:
                        with gpu_lock:
                            if heads is not None:
                                heads_error=str(e)
                                heads=None
                                traceback.print_exc()
                if pending:
                    run(work/'android_textures.wasm','--pack',pending)
                for b in missing:
                    f=temp/f'{depth}-{b}.raw'
                    if GEN['valid'](f,depth):
                        f.replace(valid/f.name)
                missing=[b for b in missing if not (valid/f'{depth}-{b}.raw').exists()]
                if not missing:
                    break
            if len(missing)!=len(todo):
                merge(valid)
            return completed(name)

    def multi(flop):
        nonlocal gpu,gpu_error
        batch=list(three_boards(flop))
        with tempfile.TemporaryDirectory(dir=work/'scratch') as tmp:
            folder=Path(tmp)
            missing=batch
            backend='cpu'
            # Only the tested single-round flop game uses the accelerator.
            # Keep the CPU path for turns, rivers and all failed device attempts.
            with gpu_lock:
                if gpu is not None:
                    try:
                        for iters in (16,32,64):
                            rows=gpu.solve(flop,iters)
                            if 0<=float(rows.splitlines()[0].split('\t')[7])<=1:
                                (folder/f'20-{flop}.tsv').write_text(rows,encoding='ascii')
                                missing=batch[1:]
                                backend='opencl '+three_device
                                print('GPU flop',flop,iters,flush=True)
                                break
                    except Exception as e:
                        gpu_error=str(e)
                        gpu=None
                        traceback.print_exc()
            for iterations in (16,32,64):
                execute([*node,str(work/'android_three.wasm'),tmp,'20',str(iterations),*missing],
                        'three-'+flop+'.log',5)
                missing=[b for b in missing if not 0 <= float((folder/f'20-{b}.tsv').read_text().splitlines()[0].split('\t')[7]) <= 1]
                if not missing:
                    break
            path=folder/'result.zip'
            with zipfile.ZipFile(path,'w',zipfile.ZIP_DEFLATED) as z:
                data=[]
                for b in batch:
                    if b in missing:
                        continue
                    for row in (folder/f'20-{b}.tsv').read_text().splitlines():
                        fields=row.split('\t')
                        if len(fields)!=8 or fields[0]!=b or sum(map(int,fields[5].split('|')))!=1000:
                            raise ValueError('Invalid three-player result')
                        data.append(row)
                if not data:
                    raise ValueError('No converged results')
                z.writestr('decisions.tsv','\n'.join(data)+'\n')
                z.writestr('skipped.txt','\n'.join(missing))
                z.writestr('flop-backend.txt',backend)
            path.replace(work/'three'/f'{flop}.zip')

    def report(state):
        counts={k:len(v) for k,v in done.items()}
        store(work/'status.json',dict(state=state,pid=os.getpid(),updated=iso(time.time()),
              start=iso(conf['start']),deadline=iso(end),workers=jobs,active=[x[0] for x in active.values()],
              heads_up_roots=sum(counts.values()),previous=started,by_model=counts,
              three_way_flops=len(three),unconverged={k:sorted(v) for k,v in passed.items() if v},
              errors=errors,three_flop_device=three_device if gpu is not None else 'cpu',
              gpu_error=gpu_error,heads_up_device=heads_device if heads is not None else 'cpu',
              heads_gpu_error=heads_error,heads_gpu_verified_this_session=verified))

    with futures.ThreadPoolExecutor(max_workers=jobs) as pool:
        while True:
            closing=(work/'STOP').exists() or time.time()>=end-15
            if shutil.disk_usage(work).free < 5*1024**3:
                errors['disk']='Less than 5 GiB free'
                closing=True
            while not closing and len(active)<jobs:
                busy={x[0] for x in active.values()}
                hu_options=[k for k in models if k not in busy and k not in failed and
                            len(done[k])+len(passed[k])<len(boards)]
                next_three=next((b for b in boards if b not in three and 'three/'+b not in busy
                                 and 'three/'+b not in failed),None)
                if next_three and (not hu_options or sum(s.startswith('three/') for s in busy)<min(2,jobs)):
                    active[pool.submit(multi,next_three)]=('three/'+next_three,[])
                elif hu_options:
                    name=min(hu_options,key=lambda k:len(done[k])+len(passed[k]))
                    count=len(done[name])
                    size=8 if count<80 else 16 if count<320 else 24
                    batch=[b for b in boards if b not in done[name] and b not in passed[name]][:size]
                    active[pool.submit(hu,name,batch)]=(name,batch)
                else:
                    break
            if time.time()-tick>5 or not active:
                report('finishing' if closing else 'running')
                tick=time.time()
            if not active:
                break
            finished,_=futures.wait(active,timeout=5,return_when=futures.FIRST_COMPLETED)
            for task in finished:
                name,batch=active.pop(task)
                try:
                    result=task.result()
                    if name.startswith('three/'):
                        three.add(name[6:])
                    else:
                        done[name]=result
                        passed[name].update(set(batch)-result)
                except (sp.TimeoutExpired,TimeoutError):
                    if time.time()<end-16:
                        raise
                except Exception as error:
                    failed.add(name)
                    errors[name]=str(error)
                    traceback.print_exc()
        report('stopped' if (work/'STOP').exists() else 'complete with errors' if errors else 'complete')

    # Export locally, keeping checkpoints for subsequent expansion. Nothing is pushed.
    if (work/'STOP').exists():
        return
    target=work/'release'
    target.mkdir(exist_ok=True)
    rows=[]
    for name in sorted(models):
        if not checkpoint(name).exists():
            continue
        with tempfile.TemporaryDirectory(dir=work/'scratch') as tmp:
            sp.run([*java,'--export',str(checkpoint(name)),tmp],check=True,creationflags=flags)
            path=Path(tmp)/'data.zip'
            with zipfile.ZipFile(path,'w',zipfile.ZIP_DEFLATED) as z:
                for table in sorted(Path(tmp).glob('*.tsv')):
                    z.writestr(zipfile.ZipInfo(table.name),table.read_bytes(),compress_type=zipfile.ZIP_DEFLATED)
            digest=hashlib.sha256(path.read_bytes()).hexdigest()
            rows.append(f'{name}\t{path.stat().st_size}\t{digest}')
            path.replace(target/(digest+'.zip'))
    (target/'index.tsv').write_bytes(('\n'.join(rows)+'\n').encode())
    if three:
        sp.run([*java[:-1],'org.gtopen.coach.core.PackThree',str(work/'three'),
                str(target/'three.tsv')],check=True,creationflags=flags)
    report('exported with errors' if errors else 'exported')


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--work',type=Path,required=True)
    parser.add_argument('--seed',type=Path,default=ROOT/'output/packs-v1')
    parser.add_argument('--wasm',type=Path,default=ROOT/'target/android/wasm32-wasip1/release/examples')
    parser.add_argument('--jobs',type=int,help='Number of local workers, also adjustable on resume')
    parser.add_argument('--three-device',help='OpenCL device name for verified three-player flops on resume')
    parser.add_argument('--heads-device',help='OpenCL device name for heads-up DCFR with CPU best-response checks')
    parser.add_argument('--hours',type=float,default=24)
    args=parser.parse_args()
    capacity=os.cpu_count() or 1
    if not 0<args.hours<=24 or (args.jobs is not None and not 1<=args.jobs<=capacity):
        parser.error(f'Choose up to {capacity} workers and 24 hours')
    work=args.work.resolve()
    work.mkdir(parents=True,exist_ok=True)
    with (work/'campaign.lock').open('a+b') as lock:
        if os.name=='nt':
            import msvcrt
            lock.seek(0)
            msvcrt.locking(lock.fileno(),msvcrt.LK_NBLCK,1)
        else:
            import fcntl
            fcntl.flock(lock,fcntl.LOCK_EX | fcntl.LOCK_NB)
        conf=staging(work,args.wasm,args.seed,args.hours,args.jobs or min(7,capacity))
        if not (work/'classes/org/gtopen/coach/core/PackThree.class').exists():
            core=ROOT/'android/src/main/java/org/gtopen/coach/core'
            sp.run(['javac','--release','17','-encoding','UTF-8','-cp',str(work/'classes'),
                    '-d',str(work/'classes'),str(core/'ThreeBook.java'),str(TOOLS/'PackThree.java')],check=True)
        if args.jobs is not None and args.jobs!=conf['jobs']:
            conf['jobs']=args.jobs
            store(work/'plan.json',conf)
        print('GTOpen local run',os.getpid(),iso(conf['start']),iso(conf['deadline']),flush=True)
        if os.name=='nt':
            ctypes.windll.kernel32.SetThreadExecutionState(0x80000001)
        try:
            solve(work,conf,args.three_device,args.heads_device,args.wasm)
        finally:
            if os.name=='nt':
                ctypes.windll.kernel32.SetThreadExecutionState(0x80000000)
