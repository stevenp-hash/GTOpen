// Fixed half-pot bet, no raises, optional forced check after calling IP.
// Each hand stores (bet when checked to or first, call when facing a bet).
// Each turn or river history is contiguous in card order, skipping exposed cards.
#define RIVER 148
#define RUNS 2352
#define MAXH 512
float path_weight(int p, float2 s, int path) {
    if (path==0) return 1-s.x;
    if (path==1) return p?s.x:(1-s.x)*s.y;
    return p?s.y:s.x;
}
__kernel void turn_reach(int p, int n, __global const ulong *hands, __global const ulong *turns,
                        __global const float2 *sigma, __global float *reach) {
    int k=get_global_id(0), turn=k/n;
    reach[n+k]=(turns[turn%49]&hands[k%n]) ? 0.0f :
        reach[k%n]*path_weight(p,sigma[k%n],turn/49);
}

float2 match2(float2 r) {
    r=fmax(0.0f,r);
    if(r.x+r.y<=1e-12f) return (float2)(0.5f);
    if(!r.x) return (float2)(0,1);
    if(!r.y) return (float2)(1,0);
    return r/(r.x+r.y);
}

float back(int p,int k, float own, float2 sig, float3 branches, float fold, float win,
           float2 discount, int mode, __global float4 *regret, __global float4 *average,
           __global float2 *next) {
    if (!mode) return branches.x;
    float4 action;
    float2 val;
    float4 mix=(float4)(1-sig.x,sig.x,1-sig.y,sig.y);
    action.zw=(float2)(-fold,p?branches.z:branches.y);
    val.y=dot(action.zw,mix.zw);
    action.xy=p ? (float2)(branches.x,branches.y+win) :
                  (float2)(branches.x+val.y,branches.z+win);
    val.x=dot(action.xy,mix.xy);
    float4 r=regret[k];
    r=r*select((float4)(0.5f),(float4)(discount.x),r>0.0f)+(action-val.xxyy);
    regret[k]=r;
    float response=p?own:own*mix.x;
    average[k]=average[k]*discount.y+mix*(float4)(own,own,response,response);
    next[k]=(float2)((mode==1&&!p)?0.0f:match2(r.xy).y,match2(r.zw).y);
    return p?val.x+val.y:val.x;
}

// River: one group per board and history, tiled over the acting player's hands.
// Cache opponent reach and action probabilities once per tile.
__kernel void river(int p,int n,int m, __global const int *lines,
                    __global const float4 *config,
                    __global const ulong *ph, __global const ulong *qh,
                    __global const uint *pr, __global const uint *qr,
                    __global const float *pw, __global const float *qw,
                    __global float2 *ps, __global const float2 *qs,
                    __global float4 *reg, __global float4 *avg,
                    __global float *result,float pos,float disc) {
    int tid=get_local_id(0),i=get_global_id(0),u=get_global_id(1);
    int line=lines[u/RUNS], b=u%RUNS, slot=RIVER+line*RUNS+b;
    int parent=1+line/3*49+b/48, path=line%3;
    float4 cfg=config[4+line];
    int mode=(int)cfg.z;
    __local float4 opp[MAXH];
    __local ulong mask[MAXH];
    __local uint rank[MAXH];
    for (int j=tid;j<m;j+=128) {
        uint r=qr[j*RUNS+b];
        float w=r ? qw[parent*m+j]*path_weight(1-p,qs[parent*m+j],path) : 0.0f;
        float2 s=qs[slot*m+j];
        float checked=1.0f-s.x;
        opp[j]=w*(p ? (float4)(checked,checked*s.y,s.x,checked*(1.0f-s.y))
                    : (float4)(checked,s.x,s.y,1.0f-s.y));
        mask[j]=qh[j];
        rank[j]=r;
    }
    barrier(CLK_LOCAL_MEM_FENCE);
    if(i>=n) return;
    int k=slot*n+i;
    uint r=pr[i*RUNS+b];
    if(!r) { result[k]=0; return; }
    ulong h=ph[i];
    float3 cf=(float3)(0);
    float2 folds=(float2)(0);
    for(int j=0;j<m;j++) {
        float4 v=(mask[j]&h)?(float4)(0):opp[j];
        float cmp=(float)((int)(r>rank[j])-(int)(r<rank[j]));
        cf+=cmp*v.xyz;
        folds+=(float2)(p?v.z:v.y,v.w);
    }
    float own=pw[parent*n+i]*path_weight(p,ps[parent*n+i],path);
    result[k]=back(p,k,own,ps[k],cf*cfg.xyy,folds.x*cfg.x,folds.y*cfg.x,
                   (float2)(pos,disc),mode,reg,avg,ps);
}

// Sum all legal cards, including the forced runout on called all-ins.
// The four private cards leave 45 legal turns and 44 legal rivers.
__kernel void earlier(int p,int n,int m,int turn,
                      __global const float4 *config,
                      __global const ulong *ph, __global const ulong *qh,
                      __global const ulong *turns,
                      __global const float *pw, __global const float *qw,
                      __global float2 *ps, __global const float2 *qs,
                      __global float4 *reg, __global float4 *avg,
                      __global float *result,float pos,float disc) {
    int i=get_global_id(0),u=get_global_id(1),slot=turn?1+u:0;
    int k=slot*n+i, line=turn?1+u/49:0;
    ulong h=ph[i];
    if(turn && (turns[u%49]&h)) { result[k]=0; return; }
    float4 cfg=config[line];
    int mode=(int)cfg.z;
    if (mode<0) { result[k]=0; return; }
    float3 cf=(float3)(0);
    int start=turn?RIVER+u/49*3*RUNS+(u%49)*48:1;
    int size=turn?48:49, offset=turn?RUNS:49;
    for(int j=0;j<size;++j) {
        int x=(start+j)*n+i;
        cf.x+=result[x];
        if(mode) {
            cf.y+=result[x+offset*n];
            if(mode==2) cf.z+=result[x+2*offset*n];
        }
    }
    cf/=turn?44.0f:45.0f;
    float2 folds=(float2)(0);
    for(int j=0;j<m;j++) {
        float w=(h&qh[j])?0:qw[slot*m+j];
        float2 s=qs[slot*m+j];
        folds+=w*(float2)(s.x, (p?1-s.x:1.0f)*(1-s.y));
    }
    result[k]=back(p,k,pw[k],ps[k],cf,folds.x*cfg.x,folds.y*cfg.x,
                   (float2)(pos,disc),mode,reg,avg,ps);
}

__kernel void export_mix(__global const float4 *average, __global ushort2 *packed_mix) {
    int k=get_global_id(0);
    float4 a=average[k];
    packed_mix[k]=convert_ushort2_sat_rte(65535.0f*(float2)(match2(a.xy).y,match2(a.zw).y));
}
