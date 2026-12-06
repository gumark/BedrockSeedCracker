// Production kernel at 6d5d8b6, retained only for paired performance measurements.
#define MULTIPLY 25214903917UL
#define ADD 11UL
#define MASK 281474976710655UL
#define ID_LIMIT (1L << 30)

__kernel void crack(__global const long* lowBitsPointer, __constant const long* tests, __global long* resultsAll, __global int* resultsIndex, int resultsCapacity) {
    const long lowBits = lowBitsPointer[0];
    for (long id = (long) get_global_id(0); id < ID_LIMIT; id += (long) get_global_size(0)) {
        const long base = (id << 6 | lowBits) << 12;
        long path = 0;
        int pending = 0;
        int depth = 0;
        while (1) {
            const long upperBits = base | path;
            const int unknownBits = 12 - depth;
            const long lowerBitMask = (1L << unknownBits) - 1;
            const long sub = lowerBitMask * MULTIPLY;
            const long hashMask = MASK ^ lowerBitMask;
            const long compare = 225179984723968L - sub;
            if ((((upperBits ^ (tests[0] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare &&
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
                (((upperBits ^ (tests[19] & hashMask)) * MULTIPLY + ADD) & MASK) >= compare) {
                if (unknownBits == 0) {
                    int resultIdx = atomic_inc(resultsIndex);
                    if (resultIdx < resultsCapacity) resultsAll[resultIdx] = upperBits;
                } else {
                    pending |= 1 << depth;
                    depth++;
                    continue;
                }
            }
            if (pending == 0) break;
            int level = 31 - clz(pending);
            pending &= ~(1 << level);
            long split = 1L << (11 - level);
            path = (path & ~(split - 1)) | split;
            depth = level + 1;
        }
    }
}
