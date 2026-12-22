"""Run one reference board per model against the original GTOpen raw exports."""
import argparse
import runpy
import struct
import tempfile
import time
from pathlib import Path
import numpy as np
from heads_gpu import HERE,HeadsGPU,run_one

GEN=runpy.run_path(str(HERE.parent/'build-packs.py'))


def root(path):
    with path.open('rb') as f:
        _,_,steps,gap=struct.unpack('<4sBIf',f.read(13))
        n,line,p,face=struct.unpack('BBBB',f.read(4))
        if (n,line,p,face)!=(3,0,0,0):
            raise ValueError('Unexpected root')
        board=f.read(3)
        value=mass=0
        while f.read(1)[0]!=255:
            f.read(1)
            w,s=struct.unpack('<ff',f.read(8))
            value+=w*s
            mass+=w
    return board,steps,gap,value/mass


def verify(engine,wasm,seed):
    scores=[]
    start=time.perf_counter()
    with tempfile.TemporaryDirectory() as tmp:
        folder=Path(tmp)
        for i,model in enumerate(GEN['plans']()):
            name,depth,_,paid,*_=model
            board=GEN['BOARDS'][i%len(GEN['BOARDS'])]
            path=name+'-to-4.4' if depth==8 and paid==4.4 else name
            file=f'{depth}-{board}.raw'
            cpu=root(seed/path/'raw'/file)
            run_one(engine,wasm,HERE.parent/'solve-textures.mjs',model,folder,board,cpu[1])
            gpu=root(folder/file)
            if cpu[:2]!=gpu[:2] or not (0<=gpu[2]<=1):
                raise ValueError(f'Invalid or unconverged result {model[0]} {board} {gpu}')
            scores.append([cpu[2],gpu[2],abs(cpu[2]-gpu[2]),100*abs(cpu[3]-gpu[3])])
            (folder/file).unlink()
    print(f'{len(scores)} comparisons in {time.perf_counter()-start:.1f}s')
    print('CPU gap %, GPU gap %, absolute gap difference, absolute root frequency difference (pp)')
    print('mean',np.mean(scores,axis=0),'max',np.max(scores,axis=0))
    if not np.isfinite(scores).all() or np.mean(scores,axis=0)[3]>2.0:
        raise ValueError('Review divergence from CPU')


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('device')
    parser.add_argument('wasm',type=Path)
    parser.add_argument('seed',type=Path)
    args=parser.parse_args()
    verify(HeadsGPU(args.device),args.wasm,args.seed)
