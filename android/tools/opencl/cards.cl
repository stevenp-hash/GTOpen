// Seven-card strength, higher wins. Four 13-bit suit masks in 16-bit lanes.
// Within a category compare made ranks first, then a kicker bit mask.
uint high(uint m) { return 31u-clz(m); }
uint keep(uint m, uint n) {
    while (popcount(m)>n) m&=m-1;
    return m;
}
uint straight(uint m) {
    uint runs=m & (m>>1) & (m>>2) & (m>>3) & (m>>4);
    if (runs) return high(runs)+4;
    return (m & 0x100fu)==0x100fu ? 3u : 0u;
}
uint strength(ulong cards) {
    uint a=cards&8191, b=(cards>>16)&8191, c=(cards>>32)&8191, d=cards>>48;
    uint allr=a|b|c|d, pairs=(a&b)|(c&d)|((a|b)&(c|d));
    uint trips=((a&b)&(c|d))|((c&d)&(a|b)), quad=a&b&c&d;
    uint flush=popcount(a)>=5?a:popcount(b)>=5?b:popcount(c)>=5?c:popcount(d)>=5?d:0;
    uint run=straight(flush);
    if (run) return (8u<<24)+run;
    if (quad) return (7u<<24)+(high(quad)<<16)+high(allr^quad);
    if (trips) {
        uint t=high(trips), other=pairs^(1u<<t);
        if (other) return (6u<<24)+(t<<16)+high(other);
    }
    if (flush) return (5u<<24)+keep(flush,5);
    run=straight(allr);
    if (run) return (4u<<24)+run;
    if (trips) return (3u<<24)+(high(trips)<<16)+keep(allr^trips,2);
    if (popcount(pairs)>=2) {
        uint two=keep(pairs,2);
        return (2u<<24)+(two<<8)+high(allr^two);
    }
    if (pairs) return (1u<<24)+(high(pairs)<<16)+keep(allr^pairs,3);
    return keep(allr,5);
}

__kernel void ranks(__global const ulong *hands, __global const ulong *boards,
                    __global uint *rank, int count) {
    int k=get_global_id(0);
    ulong h=hands[k/count], b=boards[k%count];
    rank[k]=(!h || (h&b))?0:strength(h|b);
}
