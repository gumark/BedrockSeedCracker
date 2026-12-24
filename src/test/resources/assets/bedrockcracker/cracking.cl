// Historical DFS kernel retained for bounded correctness checks and paired benchmarks.
#define MULTIPLY 25214903917UL
#define ADD 11UL
#define MASK 281474976710655UL
#define ID_LIMIT (1L << 30)

static inline int passes(__constant const long* tests, long upperBits, long hashMask, long compare) {
    return ((((upperBits ^ (tests[0] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[1] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[2] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[3] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[4] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[5] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[6] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[7] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[8] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[9] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[10] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[11] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[12] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[13] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[14] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[15] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[16] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[17] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[18] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
            (((upperBits ^ (tests[19] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare);
}

// Each work item walks many seeds in a grid-stride loop (far fewer work items
// -> far less scheduling overhead), and the depth-first search over the 12
// unknown bits uses only scalar registers: the "stack" is encoded as the
// current bit `path` plus a `pending` bitset of unexplored sibling branches.
// The previous queue arrays were dynamically indexed, which makes GPU drivers
// (especially Intel) spill them to slow per-thread scratch memory.
__kernel void crack(__global const long* lowBitsPointer, __constant const long* tests, __global long* resultsAll, __global int* resultsIndex, int resultsCapacity) {
    const long lowBits = lowBitsPointer[0];

    for (long id = (long) get_global_id(0); id < ID_LIMIT; id += (long) get_global_size(0)) {
        const long base = (id << 6 | lowBits) << 12;

        // The common rejection path has constant masks and bounds. Keep it
        // separate from the rarely-entered variable-depth traversal.
        if (!passes(tests, base, MASK ^ 4095L, 225179984723968L - 4095L * MULTIPLY)) continue;

        long path = 0;   // bits of the 12-bit suffix fixed so far, in their final positions
        int pending = 1; // root's second child remains unexplored
        int depth = 1;   // root passed; descend directly into its first child

        while (1) {
            const long upperBits = base | path;
            const int unknownBits = 12 - depth;

            const long lowerBitMask = (1L << unknownBits) - 1;
            const long sub = lowerBitMask * MULTIPLY;
            const long hashMask = MASK ^ lowerBitMask;
            // ceil(0.8 * 2^24) << 24: exact nextFloat threshold at roof Y=123.
            const long compare = 225179984723968L - sub;

            if (passes(tests, upperBits, hashMask, compare)) {

                if (unknownBits == 0) {
                    // the counter keeps going past the limit so the host can detect overflow,
                    // but never write outside the results buffer
                    int resultIdx = atomic_inc(resultsIndex);
                    if (resultIdx < resultsCapacity) {
                        resultsAll[resultIdx] = upperBits;
                    }
                } else {
                    // both children are worth exploring: remember the second one, descend into the first
                    pending |= 1 << depth;
                    depth++;
                    continue;
                }
            }

            // this node and its whole subtree are done -> jump to the next unexplored branch
            if (pending == 0) break;

            int level = 31 - clz(pending); // deepest pending sibling
            pending &= ~(1 << level);

            long split = 1L << (11 - level);
            path = (path & ~(split - 1)) | split; // keep higher bits, clear deeper ones, take second branch
            depth = level + 1;
        }
    }
}
