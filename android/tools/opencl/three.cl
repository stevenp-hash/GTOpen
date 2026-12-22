// The only bet is on the selected street. All later cards are checked down.
// Equities are conditional on the six unexposed cards, even after a fold.
// Compute each triple once and reuse across DCFR iterations and best responses.
#ifndef THREE_STRIDE
#define THREE_STRIDE 64
#endif
__kernel void equities(__global const ulong *hands, __global const uint *rank,
                       int nb, int n1, int n2, __global float8 *equity) {
    int k=get_global_id(0);
    int a=k/(n1*n2), b=THREE_STRIDE+(k/n2)%n1, c=2*THREE_STRIDE+k%n2;
    ulong x=hands[a], y=hands[b], z=hands[c];
    if ((x&y)|((x|y)&z)) { equity[k]=(float8)(0); return; }
    int8 sum=(int8)(0);
    for(int j=0;j<nb;++j) {
        uint r=rank[a*nb+j], s=rank[b*nb+j], t=rank[c*nb+j];
        if (!r || !s || !t) continue;
        uint m=max(max(r,s),t);
        int unit=6/((r==m)+(s==m)+(t==m));
        sum+=(int8)((r==m)*unit,(s==m)*unit,(t==m)*unit,
                    3*((r>=s)+(r>s)),3*((s>=t)+(s>t)),3*((t>=r)+(t>r)),6,0);
    }
    equity[k]=convert_float8(sum)/(float)sum.s6;
}

__kernel void average(__global const float2 *acc, __global float *strategy) {
    int i=get_global_id(0);
    float2 s=acc[i];
    strategy[i]=(s.x+s.y)>0 ? s.y/(s.x+s.y) : 0.5f;
}
