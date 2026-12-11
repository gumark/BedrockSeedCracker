#define MULTIPLY 25214903917UL
#define BUCKET_BITS 5
#define BUCKETS (1 << BUCKET_BITS)
#define WORDS 64
#define PAIRS 10
#define PAIR_TABLE_WORDS (BUCKETS * BUCKETS * WORDS)
#define TESTS 20

// Emits conservative root prefixes. The host performs the original exact checks.
// One workgroup handles one 4096-prefix group. Thirty-two work items process two
// words each while sharing the ten paired bucket offsets in local memory.
__kernel void filter_roots(__global const ulong* tables, __constant const ulong* hashes,
        __global ulong* roots, __global int* count, int capacity, ulong start, ulong end) {
    __local uint offsets[PAIRS];
    const uint column = get_local_id(0);
    if (column < PAIRS) {
        uint first = column << 1;
        uint group = (uint) ((start >> 12) + get_group_id(0));
        uint highHash = (uint) (hashes[first] >> 24) & 0xffffff;
        uint firstBucket = (((group ^ highHash) * (uint) MULTIPLY) & 0xffffff) >> (24 - BUCKET_BITS);
        highHash = (uint) (hashes[first + 1] >> 24) & 0xffffff;
        uint secondBucket = (((group ^ highHash) * (uint) MULTIPLY) & 0xffffff) >> (24 - BUCKET_BITS);
        offsets[column] = (firstBucket * BUCKETS + secondBucket) * WORDS;
    }
    barrier(CLK_LOCAL_MEM_FENCE);
    for (uint wordColumn = column; wordColumn < WORDS; wordColumn += get_local_size(0)) {
        ulong word = (start >> 6) + get_group_id(0) * WORDS + wordColumn;
        if (word >= (end >> 6)) return;
        ulong candidates = tables[offsets[0] + wordColumn];
        for (uint pair = 1; pair < PAIRS && candidates != 0; pair++) {
            candidates &= tables[pair * PAIR_TABLE_WORDS + offsets[pair] + wordColumn];
        }
        while (candidates != 0) {
            uint bit = 63 - clz(candidates & -candidates);
            int index = atomic_inc(count);
            if (index < capacity) roots[index] = ((word << 6) | bit) << 12;
            candidates &= candidates - 1;
        }
    }
}
