// Single betting street, equal effective stacks. Every legal runout is included.
// Packed equities use the same layout as three.cl. s6 is the legality mask.
__kernel void pairs(__global const ulong *hands, __global const uint *rank,
                    int stride, int runs, int n1, __global float8 *equity) {
    int k=get_global_id(0), a=k/n1, b=stride+k%n1;
    if (hands[a]&hands[b]) {equity[k]=(float8)(0); return;}
    int win=0, n=0;
    for(int j=0;j<runs;j++) {
        uint x=rank[a*runs+j], y=rank[b*runs+j];
        if (x && y) {win+=(x>y)+(x>=y); n+=2;}
    }
    float w=(float)win/n;
    equity[k]=(float8)(w,1.0f-w,0,0,0,0,1,0);
}

// The policy for an action is stored on its child node. Each independent
// reach includes only that player's earlier actions and starting weight.
__kernel void forward(__global const int4 *info,__global const float *prob,
                      __global const float *start,__global float *reach,int width,int size) {
    int p=get_global_id(2),h=get_global_id(0),i=get_global_id(1);
    float w=start[p*width+h];
    for(int j=i;j>0;j=info[j].x) {
        if(info[info[j].x].y==p) w*=prob[j*width+h];
    }
    reach[(p*size+i)*width+h]=w;
}

__kernel void leaves(int p,int seats,int width,int size,int n0,int n1,int n2,
                     __global const float8 *equity,__global const float *reach,
                     __global const int *leaf,__global const int *live,__global const float4 *pot,
                     __global float4 *v) {
    int h=get_group_id(0), lane=get_local_id(0), id=leaf[get_group_id(1)];
    int q=(p+1)%seats,r=(p+2)%seats;
    int nq=q==0?n0:q==1?n1:n2;
    int nr=seats==2?1:(r==0?n0:r==1?n1:n2);
    int alive=live[id], players=popcount((uint)alive);
    float cost=pot[id][p],total=pot[id].w;
    float2 sums=(float2)(0);
    for (int j=lane;j<nq*nr;j+=64) {
        int a=j/nr,b=j%nr;
        float w=reach[(q*size+id)*width+a];
        if(seats==3) w*=reach[(r*size+id)*width+b];
        int k=seats==2?(p==0?h*n1+a:a*n1+h):
               (p==0?(h*n1+a)*n2+b:p==1?(b*n1+h)*n2+a:(a*n1+b)*n2+h);
        float8 e=equity[k];
        float share=0;
        if (alive & (1<<p)) {
            if(players==1) share=e.s6;
            else if(players==seats) share=e[p];
            else share=(alive&(1<<q))?e[3+p]:e.s6-e[3+r];
        }
        sums+=w*(float2)(total*share-cost*e.s6,e.s6);
    }
    __local float2 reduce[64];
    reduce[lane]=sums;
    for(int offset=32;offset;offset>>=1) {
        barrier(CLK_LOCAL_MEM_FENCE);
        if(lane<offset) reduce[lane]+=reduce[lane+offset];
    }
    if(!lane) v[id*width+h]=(float4)(reduce[0].x,reduce[0].x,reduce[0].y,0);
}

// Reverse pre-order traversal. Accumulate regrets against the other seats,
// best-response values, expected values and compatible hand mass.
__kernel void backward(int p,int width,int size,__global const int4 *info,
                      __global const int *kids,__global const float *reach,
                      __global float4 *v,__global float *prob,__global float *reg,
                      __global float *acc,float pos,float disc) {
    int h=get_global_id(0);
    for(int i=size-1;i>=0;--i) {
        int4 node=info[i];
        if (!node.w) continue;
        int own=(node.y==p), start=node.z;
        float4 sum=(float4)(0);
        float best=-1e30f;
        for(int j=0;j<node.w;++j) {
            int k=kids[start+j]*width+h;
            float4 child=v[k];
            sum+=child*(own?prob[k]:1.0f);
            best=fmax(best,child.y);
        }
        if(own) sum.y=best;
        v[i*width+h]=sum;
        if(!own || pos<0) continue;
        float denom=0,w=reach[(p*size+i)*width+h];
        for(int j=0;j<node.w;++j) {
            int k=kids[start+j]*width+h;
            float prev=reg[k];
            reg[k]=prev*(prev>0?pos:0.5f)+(v[k].x-sum.x);
            acc[k]=acc[k]*disc+prob[k]*w;
            denom+=fmax(reg[k],0.0f);
        }
        for(int j=0;j<node.w;++j) {
            int k=kids[start+j]*width+h;
            prob[k]=denom>1e-12f?fmax(reg[k],0.0f)/denom:1.0f/node.w;
        }
    }
}
__kernel void mean_policy(int width,__global const int4 *info,__global const int *kids,
                           __global const float *acc,__global float *prob) {
    int h=get_global_id(0);
    int4 node=info[get_global_id(1)];
    float denom=0;
    for(int j=0;j<node.w;j++) denom+=acc[kids[node.z+j]*width+h];
    for(int j=0;j<node.w;j++) {
        int k=kids[node.z+j]*width+h;
        prob[k]=denom>1e-12f?acc[k]/denom:1.0f/node.w;
    }
}
