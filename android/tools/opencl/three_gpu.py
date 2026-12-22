"""Restricted OpenCL port of the single-round GTOpen three-player study game."""
from pathlib import Path
import itertools
import math
import time
import numpy as np
import pyopencl as cl

from three_tree import PATH, NODES, describe, kernel

HERE=Path(__file__).resolve().parent
RANGES=(
    '55,88,TT,AQs,KQs,QJs,JTs,87s,A5s',
    '44,77,99,A9s,K9s,QTs,J9s,98s,76s,65s,54s',
    '66,JJ,AA,AKo,AJs,KTs,QJs,T9s,97s,76s,A4s',
)
DECK={r+s:1<<(16*i+j) for i,s in enumerate('cdhs') for j,r in enumerate('23456789TJQKA')}


def hands(desc):
    combo=set()
    for term in desc.split(','):
        for a,b in itertools.product('cdhs',repeat=2):
            if (term[0]==term[1] and a==b) or (len(term)==3 and (a==b)!=(term[2]=='s')):
                continue
            combo.add(DECK[term[0]+a]|DECK[term[1]+b])
    if not 0<len(combo)<=64:
        raise ValueError('Unexpected combo count')
    return sorted(combo)


def prepare(board):
    cards=[DECK[board[i:i+2]] for i in range(0,len(board),2)]
    if not 3<=len(cards)<=5 or len(set(cards))!=len(cards):
        raise ValueError('Bad board')
    mask=sum(cards)
    runs=np.array([mask+sum(pair) for pair in itertools.combinations(
        [c for c in DECK.values() if not c&mask],5-len(cards))],np.uint64)
    pockets=np.zeros((3,64),np.uint64)
    counts=[]
    for p,desc in enumerate(RANGES):
        combos=[h for h in hands(desc) if not h&mask]
        counts.append(np.int32(len(combos)))
        pockets[p,:len(combos)]=combos
    return counts,runs,pockets


def summarize(board, n, iters, strategy, values):
    # The opponent-weighted values omit the traverser's prior actions.
    # Substitute optimal responses in the earlier check for the best response.
    mass,gaps,mixes=[],[],{}
    for p,ids in enumerate(NODES):
        w=values[p,:n[p]].astype(np.float64)
        v=w[:,:8].reshape(-1,4,2)
        s=strategy[ids,:n[p]].T.astype(np.float64)
        ev=v[:,:,0]*(1-s)+v[:,:,1]*s
        best=v.max(axis=2)
        reach=w[:,8:].copy()
        root=v[:,0,:].copy()
        for j,i in enumerate(ids):
            if (p,0) in PATH[i]:
                reach[:,j]*=1-s[:,0]
                root[:,0]+=best[:,j]
        mass.append(reach[:,0].sum())
        gaps.append(float((root.max(axis=1)+best[:,1:].sum(axis=1)
                        -sum(best[:,j] for j,i in enumerate(ids) if (p,0) in PATH[i])
                        -ev[:,0]-sum(ev[:,j]*((1-s[:,0]) if (p,0) in PATH[i] else 1)
                                    for j,i in enumerate(ids) if j)).sum()))
        for j,i in enumerate(ids):
            mixes[i]=(float((reach[:,j]*s[:,j]).sum()),float(reach[:,j].sum()))
    total=mass[0]
    # SB is the only seat always acting first. Other seats' initial decisions
    # may be bypassed when an earlier player bets.
    gap=sum(max(x,0) for x in gaps)*100/(3*6*total)
    if not math.isfinite(gap) or not total>0 or not np.isfinite(values).all() or not np.isfinite(strategy).all():
        raise ValueError('Invalid device response')
    out=[]
    for i in sorted(mixes):
        value,weight=mixes[i]
        if weight<total*1e-6:
            continue
        freq=math.floor(1000*value/weight+0.5)
        if not 0<=freq<=1000:
            raise ValueError('Invalid action probability')
        out.append('\t'.join([board,*describe(i),f'{1000-freq}|{freq}',str(iters),f'{gap:.6f}']))
    return '\n'.join(out)+'\n'


class ThreeGPU:
    def __init__(self, device):
        candidates=[d for p in cl.get_platforms() for d in p.get_devices()
                    if d.type & cl.device_type.GPU and d.name.strip()==device]
        if not candidates:
            raise ValueError('Requested GPU unavailable')
        self.device=candidates[0]
        self.ctx=cl.Context([self.device])
        self.q=cl.CommandQueue(self.ctx)
        src='\n'.join((HERE/file).read_text() for file in ('cards.cl','three.cl'))
        src+='\n'.join(kernel(p) for p in range(3))
        self.prog=cl.Program(self.ctx,src).build(options=['-cl-std=CL1.2'])
        self.ranks=self.prog.ranks
        self.equities=self.prog.equities
        self.average=self.prog.average
        self.step=[cl.Kernel(self.prog,f'step{p}') for p in range(3)]
        def buf(size):
            return cl.Buffer(self.ctx,cl.mem_flags.READ_WRITE,size)
        self.holes,self.boards,self.rank=buf(192*8),buf(1176*8),buf(192*1176*4)
        self.equity=buf(64**3*32)
        self.prob,self.reg,self.acc=buf(768*4),buf(768*8),buf(768*8)
        self.results=buf(192*12*4)

    def solve(self, board, iters=16):
        if iters not in (16,32,64):
            raise ValueError('Unsupported iteration count')
        n,runouts,pockets=prepare(board)
        q=self.q
        count=np.int32(len(runouts))
        copy1=cl.enqueue_copy(q,self.holes,pockets,is_blocking=False)
        copy2=cl.enqueue_copy(q,self.boards,runouts,is_blocking=False)
        self.ranks(q,(192*len(runouts),),None,self.holes,self.boards,self.rank,count)
        self.equities(q,(int(np.prod(n)),),None,self.holes,self.rank,count,n[1],n[2],self.equity)
        for b in [self.reg,self.acc,self.results,self.prob]:
            cl.enqueue_fill_buffer(q,b,np.float32(0.5 if b is self.prob else 0),0,b.size)
        for t in range(1,iters+2):
            pos=np.float32(t**1.5/(t**1.5+1) if t<=iters else -1)
            disc=np.float32((t/(t+1))**2)
            if t>iters:
                self.average(q,(768,),None,self.acc,self.prob)
            for p in range(3):
                self.step[p](q,(int(n[p])*128,),(128,),self.equity,*n,self.prob,self.reg,self.acc,
                             pos,disc,self.results)
        strategy=np.empty((12,64),np.float32)
        values=np.empty((3,64,12),np.float32)
        cl.enqueue_copy(q,strategy,self.prob)
        cl.enqueue_copy(q,values,self.results)
        return summarize(board,n,iters,strategy,values)


if __name__=='__main__':
    import sys
    engine=ThreeGPU(sys.argv[1])
    for board in sys.argv[2:]:
        start=time.perf_counter()
        print(engine.solve(board),end='')
        print('Seconds:',round(time.perf_counter()-start,4))
