#ifndef MULTIPLY
#define MULTIPLY 25214903917UL
#endif
#define BUCKET_BITS 6
#define WORDS 64
#define TABLE_WORDS ((1 << BUCKET_BITS) * WORDS)

// Emits conservative root prefixes. The host performs the original exact checks.
__kernel void filter_roots(__global const ulong* tables, __constant const ulong* hashes,
        __global ulong* roots, __global int* count, int capacity, ulong start, ulong end) {
    for (ulong word = (start >> 6) + get_global_id(0); word < (end >> 6); word += get_global_size(0)) {
        ulong group = word >> 6;
        uint column = (uint) word & 63;
        ulong candidates = ~0UL;
        for (uint t = 0; t < 20 && candidates != 0; t++) {
            uint highHash = (uint) (hashes[t] >> 24) & 0xffffff;
            uint phase = (uint) ((group ^ highHash) * MULTIPLY) & 0xffffff;
            uint bucket = phase >> (24 - BUCKET_BITS);
            candidates &= tables[t * TABLE_WORDS + bucket * WORDS + column];
        }
        while (candidates != 0) {
            uint bit = 63 - clz(candidates & -candidates);
            int index = atomic_inc(count);
            if (index < capacity) roots[index] = ((word << 6) | bit) << 12;
            candidates &= candidates - 1;
        }
    }
}
