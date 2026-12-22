"""Generate the three alternating, vectorized DCFR traversals for android_three.rs."""
SEAT = ('SB','BB','BTN')
ACTOR = (0,1,2,0,1,1,2,0,0,1,2,2)
NODES = [[i for i,x in enumerate(ACTOR) if x==p] for p in range(3)]
CHILD = ((1,9),(2,6),(None,3),(4,5),(None,None),(None,None),
         (7,8),(None,None),(None,None),(10,11),(None,None),(None,None))
PATH = {}
LEAVES = []


def walk(i, path):
    if i is None:
        LEAVES.append(path)
        return
    PATH[i] = path
    for a, child in enumerate(CHILD[i]):
        walk(child, path+[(i,a)])


walk(0, [])


def describe(i):
    history = []
    for n,act in PATH[i]:
        verb = (('checks','bets') if n<3 else ('folds','calls'))[act]
        history.append(SEAT[ACTOR[n]]+' '+verb)
    return (SEAT[ACTOR[i]], ', '.join(history) or 'Start',
            '%.2f'%(7.6+3.8*sum(a for _,a in PATH[i])),
            'Check|Bet 50%' if i<3 else 'Fold|Call')


def payoff(path, p):
    # One pot = 6 units, each player's initial share is 2, a bet costs 3.
    alive = {0,1,2} - {ACTOR[i] for i,a in path if i>=3 and not a}
    paid = {ACTOR[i] for i,a in path if a}
    if p not in alive:
        share='0.0f'
    elif len(alive)==1:
        share='e.s6'
    elif len(alive)==3:
        share=f'e.s{p}'
    elif (p+1)%3 in alive:
        share=f'e.s{3+p}'
    else:
        share=f'(e.s6-e.s{3+(p+2)%3})'
    return f'({6+3*len(paid)}*{share}-{2+3*(p in paid)}*e.s6)'


def coefficient(path, p):
    return '*'.join(f's{i}' if a else f'(1.0f-s{i})' for i,a in path if ACTOR[i]!=p) or '1.0f'


def kernel(p):
    # Each group reduces the two opponents' legal distributions for one hand.
    # A player's second decisions feed into the check branch, after reduction.
    q,r=(p+1)%3,(p+2)%3
    ids=NODES[p]
    terms=[]
    for path in LEAVES:
        i,a=next((i,a) for i,a in reversed(path) if ACTOR[i]==p)
        terms.append(f'v.s{2*ids.index(i)+a} += {coefficient(path,p)}*{payoff(path,p)};')
    for j,i in enumerate(ids):
        terms.append(f'm.s{j} += {coefficient(PATH[i],p)}*e.s6;')
    read=''.join(f'float s{i}=prob[{i}*64+h{a}];' for i,a in enumerate(ACTOR) if a!=p)
    update=[]
    for j,i in enumerate(ids):
        if j and p<i and (p,0) in PATH[i]:
            update.append(f'v.s0+=dot(v.s{j*2}{j*2+1},(float2)(1-old{j},old{j}));')
    for j,i in enumerate(ids):
        reach='(1-old0)' if (p,0) in PATH[i] else '1.0f'
        update.append(f"""
        {{
            int k={i}*64+h{p};
            float2 actions=v.s{2*j}{2*j+1}, sigma=(float2)(1-old{j},old{j});
            float2 reg=regret[k];
            reg=reg*select((float2)(0.5f),(float2)(pos),reg>0.0f)+(actions-dot(actions,sigma));
            regret[k]=reg;
            acc[k]=acc[k]*disc+{reach}*sigma;
            reg=fmax(reg,0.0f);
            // A rounded 1.0 can give an unreachable branch spurious reach.
            prob[k]=reg.x+reg.y<=1e-12f ? 0.5f :
                    reg.x==0 ? 1.0f : reg.y==0 ? 0.0f : reg.y/(reg.x+reg.y);
        }}""")
    old=''.join(f'float old{j}=prob[{i}*64+h{p}];' for j,i in enumerate(ids))
    return f"""
__kernel void step{p}(__global const float8 *equity, int n0, int n1, int n2,
    __global float *prob, __global float2 *regret, __global float2 *acc,
    float pos, float disc, __global float *results) {{
    int tid=get_local_id(0), h{p}=get_group_id(0);
    float8 v=(float8)(0);
    float4 m=(float4)(0);
    for (int k=tid;k<n{q}*n{r};k+=128) {{
        int h{q}=k/n{r},h{r}=k%n{r};
        float8 e=equity[(h0*n1+h1)*n2+h2];
        {read}
        {''.join(terms)}
    }}
    __local float8 values[128];
    __local float4 masses[128];
    values[tid]=v; masses[tid]=m;
    for(int stride=64;stride>0;stride>>=1) {{
        barrier(CLK_LOCAL_MEM_FENCE);
        if(tid<stride) {{
            values[tid]+=values[tid+stride];
            masses[tid]+=masses[tid+stride];
        }}
    }}
    if(tid==0) {{
        v=values[0];
        if(pos<0) {{
            int off=({p}*64+h{p})*12;
            vstore8(v,0,results+off);
            vstore4(masses[0],0,results+off+8);
            return;
        }}
        {old}
        {''.join(update)}
    }}
}}
"""
