#define MULTIPLY 25214903917UL
#define BUCKET_BITS 6
#define WORDS 64
#define TABLE_WORDS ((1 << BUCKET_BITS) * WORDS)
#define TESTS 20

// Emits conservative root prefixes. The host performs the original exact checks.
// One workgroup handles one 4096-prefix group, with one work item per 64-prefix
// word. The 20 bucket offsets depend only on the group, so column 0 computes
// them once into local memory instead of every work item recomputing them.
__kernel void filter_roots(__global const ulong* tables, __constant const ulong* hashes,
        __global ulong* roots, __global int* count, int capacity, ulong start, ulong end) {
    __local uint offsets[TESTS];
    const uint column = get_local_id(0);
    const ulong group = (start >> 12) + get_group_id(0);
    if (column == 0) {
        for (uint t = 0; t < TESTS; t++) {
            uint highHash = (uint) (hashes[t] >> 24) & 0xffffff;
            uint phase = (uint) ((group ^ highHash) * MULTIPLY) & 0xffffff;
            offsets[t] = (phase >> (24 - BUCKET_BITS)) * WORDS;
        }
    }
    barrier(CLK_LOCAL_MEM_FENCE);
    ulong word = ((start >> 6) + get_group_id(0) * WORDS) + column;
    if (word >= (end >> 6)) return;
    ulong candidates = ~0UL;
    for (uint t = 0; t < TESTS && candidates != 0; t++) {
        candidates &= tables[t * TABLE_WORDS + offsets[t] + column];
    }
    while (candidates != 0) {
        uint bit = 63 - clz(candidates & -candidates);
        int index = atomic_inc(count);
        if (index < capacity) roots[index] = ((word << 6) | bit) << 12;
        candidates &= candidates - 1;
    }
}
