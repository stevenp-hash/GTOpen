"""OpenCL DCFR for the no-raise, half-pot tournament packs. GTOpen verifies each policy."""
from pathlib import Path
import struct
import subprocess as sp
import sys
import time
import numpy as np
import pyopencl as cl

HERE=Path(__file__).resolve().parent
SLOTS=148+9*2352
DECK=[r+s for r in '23456789TJQKA' for s in 'cdhs']


def card(i):
    return 1<<((i%4)*16+i//4)


def cards(board):
    flop=[DECK.index(board[i:i+2]) for i in (0,2,4)]
    if len(board)!=6 or len(set(flop))!=3:
        raise ValueError('Expected three flop cards')
    deck=[card(i) for i in range(52) if i not in flop]
    mask=sum(map(card,flop))
    return np.array(deck,np.uint64),np.array([mask+a+b for a in deck for b in deck if a!=b],np.uint64)


def layout(pot,stack):
    # mode=-1 impossible path, 0 checkdown, 1 forced OOP check, 2 all options
    def config(risk,mode):
        return (risk,min(2*risk,pot/2+stack),mode,0)
    cfg=[config(pot/2,2)]
    for line in range(4):
        risk,after,mode,_=cfg[line]
        cfg.append(config(risk,min(mode,0) if mode<=0 else 2))
        for action in (1,2):
            child=-1 if mode<action else 0 if after>=pot/2+stack-1e-8 else action
            cfg.append(config(after,child))
    return np.array(cfg,np.float32)


def ranges(path):
    data=path.read_bytes()
    at=0
    result=[]
    for _ in range(2):
        count,=struct.unpack_from('<I',data,at)
        at+=4
        if not 0<count<=512:
            raise ValueError('Unsupported range size')
        hands,weights=[],[]
        for _ in range(count):
            a,b,w=struct.unpack_from('<BBf',data,at)
            at+=6
            hands.append(card(a)|card(b))
            weights.append(w)
        result.append((np.array(hands,np.uint64),np.array(weights,np.float32)))
    if at!=len(data):
        raise ValueError('Malformed range transfer')
    return result


class HeadsGPU:
    def __init__(self,device):
        self.device=next(d for p in cl.get_platforms() for d in p.get_devices()
                         if d.type & cl.device_type.GPU and d.name.strip()==device)
        self.ctx=cl.Context([self.device])
        self.q=cl.CommandQueue(self.ctx)
        src='\n'.join((HERE/file).read_text() for file in ('cards.cl','heads.cl'))
        prog=cl.Program(self.ctx,src).build(options=['-cl-std=CL1.2'])
        self.ranks,self.reach,self.river,self.earlier,self.export=(
            prog.ranks,prog.turn_reach,prog.river,prog.earlier,prog.export_mix)

    def solve(self,folder,board,pot,stack,iters):
        q=self.q
        def buf(size):
            return cl.Buffer(self.ctx,cl.mem_flags.READ_WRITE,int(size))
        def put(arr):
            return cl.Buffer(self.ctx,cl.mem_flags.READ_ONLY|cl.mem_flags.COPY_HOST_PTR,hostbuf=arr)
        turns,runouts=cards(board)
        config=layout(pot,stack)
        lines=np.flatnonzero(config[4:,2]>=0).astype(np.int32)
        turn_b,run_b,cfg,line_b=map(put,(turns,runouts,config,lines))
        n,hand,rank,weight,policy,reg,acc=[],[],[],[],[],[],[]
        for p,(h,w) in enumerate(ranges(folder/f'{board}.ranges')):
            width=len(h)
            size=SLOTS*width
            n.append(np.int32(width))
            hand.append(put(h))
            rank.append(buf(2352*width*4))
            self.ranks(q,(2352*width,),None,hand[p],run_b,rank[p],np.int32(2352))
            weight.append(buf(148*width*4))
            cl.enqueue_copy(q,weight[p],w)
            policy.append(buf(size*8))
            reg.append(buf(size*16))
            acc.append(buf(size*16))
            for x in (acc[p],reg[p]):
                cl.enqueue_fill_buffer(q,x,np.float32(0),0,x.size)
            # Initialize the forced checks and all-in runouts explicitly.
            for k,mode in enumerate(config[:,2]):
                span=1 if k==0 else 49 if k<4 else 2352
                offset=0 if k==0 else 1+(k-1)*49 if k<4 else 148+(k-4)*2352
                initial=np.array([0.5 if mode>=2-p else 0,0.5 if mode>0 else 0],np.float32)
                cl.enqueue_fill_buffer(q,policy[p],initial,8*offset*width,8*span*width)
        result=buf(SLOTS*int(max(n))*4)
        for t in range(1,iters+1):
            pos=np.float32(t**1.5/(t**1.5+1))
            disc=np.float32((t/(t+1))**2)
            for p in range(2):
                for side in range(2):
                    self.reach(q,(147*int(n[side]),),None,np.int32(side),n[side],hand[side],
                               turn_b,policy[side],weight[side])
                o=1-p
                args=(np.int32(p),n[p],n[o])
                tail=(weight[p],weight[o],policy[p],policy[o],reg[p],acc[p],result,pos,disc)
                self.river(q,(((int(n[p])+127)//128)*128,len(lines)*2352),(128,1),*args,
                           line_b,cfg,hand[p],hand[o],rank[p],rank[o],*tail)
                for turn in (1,0):
                    self.earlier(q,(int(n[p]),147 if turn else 1),None,*args,np.int32(turn),
                                 cfg,hand[p],hand[o],turn_b,*tail)
        for p in range(2):
            count=int(n[p])*SLOTS
            self.export(q,(count,),None,acc[p],result)
            host=np.empty((count,2),np.uint16)
            cl.enqueue_copy(q,host,result)
            host.tofile(folder/f'{board}.{p}.policy')
        return list(map(int,n))


def run_one(engine,wasm,runner,model,folder,board,iters,limit=180):
    _,depth,pot,paid,oop,ip=model
    start=time.perf_counter()
    def reference(mode):
        sp.run(['node','--no-warnings',str(runner),str(wasm),str(folder),str(depth),str(iters),
                mode,str(pot),str(paid),oop,ip,board],check=True,timeout=max(1,limit-(time.perf_counter()-start)))
    reference('--ranges')
    prepare=time.perf_counter()
    widths=engine.solve(folder,board,pot,depth-paid,iters)
    solved=time.perf_counter()
    reference('--verify-gpu')
    done=time.perf_counter()
    print(f'{model[0]} {board} {widths} prepare {prepare-start:.3f}s GPU {solved-prepare:.3f}s '
          f'GTOpen {done-solved:.3f}s total {done-start:.3f}s',flush=True)
    for suffix in ['ranges','0.policy','1.policy']:
        (folder/f'{board}.{suffix}').unlink()


if __name__=='__main__':
    import runpy
    device,wasm,output,model,*boards=sys.argv[1:]
    plans=runpy.run_path(str(HERE.parent/'build-packs.py'))['plans']
    spec=next(x for x in plans() if x[0]==model)
    folder=Path(output)
    folder.mkdir(parents=True,exist_ok=True)
    engine=HeadsGPU(device)
    for board in boards:
        run_one(engine,wasm,HERE.parent/'solve-textures.mjs',spec,folder,board,36)
