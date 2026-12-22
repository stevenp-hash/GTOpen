"""Single-street discounted CFR over actual GTOpen action trees and private ranges."""
from pathlib import Path
import itertools
import math
import numpy as np
import pyopencl as cl
from heads_gpu import card,DECK,HERE

THREE_STRIDE=80  # The cold-calling range can retain all 68 combos on low boards.


class Menu:
    def __init__(self,spec,layout):
        tree=layout['tree']
        self.spec=spec
        self.seats=len(spec['ranges'])
        self.hands=layout['hands']
        self.size=len(tree['nodes'])
        self.info=np.zeros((self.size,4),np.int32)
        self.live=np.zeros(self.size,np.int32)
        self.pots=np.zeros((self.size,4),np.float32)
        self.kids=np.array(tree['children'],np.int32)
        self.decisions={}
        histories=['']*self.size
        self.initial=np.ones(self.size,np.float32)
        for i,node in enumerate(tree['nodes']):
            p=node['player']
            count=node['num_children']
            start=node['children_start']
            total=sum(node['put'])
            self.pots[i,:self.seats]=node['put']
            self.pots[i,3]=total
            if not count:
                live=node.get('live',3 if node['kind']==3 else 3^(1<<p))
                if not live or node['kind'] not in (2,3):
                    raise ValueError('Unexpected terminal')
                self.live[i]=live
                continue
            self.info[i,1:]=p,start,count
            ids=self.kids[start:start+count]
            if not np.all(ids>i):
                raise ValueError('Expected pre-order tree')
            self.info[ids,0]=i
            self.initial[ids]=1/count
            labels=[]
            for child,act in zip(ids,tree['actions'][node['actions_start']:][:count]):
                kind=act['kind']
                label=kind
                if kind in ('Bet','Raise'):
                    v=act['amount']
                    label=(f'Bet {round(100*v/spec["pot"])}%' if kind=='Bet' else f'Raise to {v:.2f} BB')
                    if abs(v-spec['behind'])<1e-5:
                        label=f'{kind} all-in {v:.2f} BB'
                labels.append(label)
                histories[child]=(histories[i]+', ' if histories[i] else '')+spec['seats'][p]+' '+label
            self.decisions[i]=(p,ids,histories[i] or 'Start',total,labels)
        self.leaf=np.flatnonzero(self.live).astype(np.int32)
        if not len(self.leaf) or len(self.kids)!=self.size-1:
            raise ValueError('Bad tree shape')


class Engine:
    def __init__(self,device):
        gpu=next(d for p in cl.get_platforms() for d in p.get_devices()
                 if d.type & cl.device_type.GPU and d.name.strip()==device)
        self.ctx=cl.Context([gpu])
        self.q=cl.CommandQueue(self.ctx)
        src='\n'.join((HERE/x).read_text() for x in ('cards.cl','three.cl','menu.cl'))
        self.program=cl.Program(self.ctx,src).build(options=['-cl-std=CL1.2',f'-DTHREE_STRIDE={THREE_STRIDE}'])
        for name in ('ranks','equities','pairs','forward','leaves','backward','mean_policy'):
            setattr(self,name,cl.Kernel(self.program,name))

    def solve(self,menu,board,limits=(32,64,128),deadline=None):
        import time
        def buf(size):
            return cl.Buffer(self.ctx,cl.mem_flags.READ_WRITE,int(size))
        def put(x,mutable=False):
            flags=cl.mem_flags.READ_WRITE if mutable else cl.mem_flags.READ_ONLY
            return cl.Buffer(self.ctx,flags|cl.mem_flags.COPY_HOST_PTR,hostbuf=np.ascontiguousarray(x))
        q=self.q
        known=[DECK.index(board[j:j+2]) for j in range(0,len(board),2)]
        if not 3<=len(known)<=5 or len(set(known))!=len(known):
            raise ValueError('Illegal board')
        mask=sum(card(i) for i in known)
        runs=np.array([mask+sum(group) for group in itertools.combinations(
            [card(i) for i in range(52) if i not in known],5-len(known))],np.uint64)
        combos=[[(a,b,w) for a,b,w in seat if a not in known and b not in known] for seat in menu.hands]
        n=list(map(len,combos))
        seats=menu.seats
        width=THREE_STRIDE if seats==3 else max(n)
        if not min(n) or max(n)>width or width>512:
            raise ValueError('Range width unsupported')
        size=menu.size
        weights=np.zeros((seats,width),np.float32)
        pocket=np.zeros((seats,width),np.uint64)
        for p,seat in enumerate(combos):
            pocket[p,:len(seat)]=[card(a)|card(b) for a,b,_ in seat]
            weights[p,:len(seat)]=[w for _,_,w in seat]
        info,kids,leaf,live,pots,hands,start=map(put,(menu.info,menu.kids,menu.leaf,menu.live,menu.pots,pocket,weights))
        rank=buf(4*pocket.size*len(runs))
        equity=buf(math.prod(n)*32)
        self.ranks(q,(pocket.size*len(runs),),None,hands,put(runs),rank,np.int32(len(runs)))
        if seats==3:
            self.equities(q,(math.prod(n),),None,hands,rank,*map(np.int32,[len(runs),n[1],n[2]]),equity)
        else:
            self.pairs(q,(math.prod(n),),None,hands,rank,*map(np.int32,[width,len(runs),n[1]]),equity)
        ws,ns=np.int32(width),np.int32(size)
        slots=size*width
        prob=put(np.repeat(menu.initial,width),True)
        reach,reg,acc,v=map(buf,(4*slots*seats,4*slots,4*slots,16*slots))
        for x in [reg,acc]:
            cl.enqueue_fill_buffer(q,x,np.float32(0),0,x.size)

        def step(p,positive,discount):
            self.forward(q,(width,size,seats),None,info,prob,start,reach,ws,ns)
            self.leaves(q,(64*n[p],len(menu.leaf)),(64,1),
                        *map(np.int32,[p,seats,width,size,*n,*([1] if seats==2 else [])]),
                        equity,reach,leaf,live,pots,v)
            self.backward(q,(n[p],),None,np.int32(p),ws,ns,info,kids,reach,v,prob,reg,acc,
                          np.float32(positive),np.float32(discount))

        for limit in limits:
            # Retry from scratch at a higher budget if the averaged profile is outside target.
            if limit!=limits[0]:
                cl.enqueue_copy(q,prob,np.repeat(menu.initial,width))
                for x in [reg,acc]:
                    cl.enqueue_fill_buffer(q,x,np.float32(0),0,x.size)
            for t in range(1,limit+1):
                for p in range(seats):
                    step(p,t**1.5/(t**1.5+1),(t/(1+t))**2)
                if t%8==0:
                    q.finish()
                    if deadline is not None and time.time()>=deadline:
                        raise TimeoutError('End of expansion window')
            self.mean_policy(q,(width,size),None,ws,info,kids,acc,prob)
            policy=np.empty((size,width),np.float32)
            cl.enqueue_copy(q,policy,prob)
            masses=[]
            ev=[]
            br=[]
            for p in range(seats):
                step(p,-1,0)
                val=np.empty((size,width,4),np.float32)
                cl.enqueue_copy(q,val,v)
                h=n[p]
                masses.append(val[:,:h,2].astype(np.float64))
                root=weights[p,:h].astype(np.float64)@val[0,:h,:3]
                ev.append(root[0]/root[2])
                br.append(root[1]/root[2])
            gap=sum(max(0,b-a) for a,b in zip(ev,br))/seats/menu.spec['pot']*100
            if not np.isfinite(ev+br).all() or abs(sum(ev))>0.0002*menu.spec['pot'] or not np.isfinite(policy).all():
                raise ValueError(f'Inconsistent values {board}: {ev}, {br}')
            if gap<=1:
                break
        all_reach=np.empty((seats,size,width),np.float32)
        cl.enqueue_copy(q,all_reach,reach)
        data=[]
        for i,(p,ids,hist,pot,labels) in menu.decisions.items():
            mix=policy[ids,:n[p]]
            if mix.min()<0 or mix.max()>1.00001 or np.max(abs(mix.sum(axis=0)-1))>1e-5:
                raise ValueError('Invalid strategy')
            # Card removal and earlier actions from every player, including folded seats.
            w=all_reach[p,i,:n[p]]*masses[p][i]
            data.append((p,hist,pot,labels,w,mix))
        return float(gap),limit,combos,data
