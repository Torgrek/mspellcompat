// MSpellCompat / Biolith 3.0.14 adapter kernel.
// This kernel computes only Climate.RTree.Node.distance(long[]) values. Biolith's original
// searchTreeGet traversal, pruning, tie handling and replacement/sub-biome logic remain in Java.
#pragma OPENCL EXTENSION cl_khr_int64_base_atomics : disable

__kernel void mspell_biolith_node_distances(
        __global const long *targets,
        __global const long *nodeBounds,
        const uint nodeCount,
        const uint queryCount,
        __global long *outDistances) {
    const size_t gid = get_global_id(0);
    const size_t total = (size_t) nodeCount * (size_t) queryCount;
    if (gid >= total) return;

    const size_t queryIndex = gid / (size_t) nodeCount;
    const size_t nodeIndex = gid - queryIndex * (size_t) nodeCount;
    const size_t targetBase = queryIndex * 7;
    const size_t boundsBase = nodeIndex * 14;
    long squaredDistance = 0;

    for (uint axis = 0; axis < 7; ++axis) {
        const long value = targets[targetBase + axis];
        const long minimum = nodeBounds[boundsBase + axis * 2];
        const long maximum = nodeBounds[boundsBase + axis * 2 + 1];
        long delta = 0;
        if (value < minimum) {
            delta = minimum - value;
        } else if (value > maximum) {
            delta = value - maximum;
        }
        squaredDistance += delta * delta;
    }

    outDistances[gid] = squaredDistance;
}
