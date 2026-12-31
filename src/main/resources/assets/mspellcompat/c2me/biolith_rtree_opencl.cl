/*
 * Biolith 3.0.14 nearest-two R-tree query kernel.
 * Each work-group handles one query. Work-items scan disjoint leaf ranges in parallel, then
 * reduce their two best distinct-biome candidates while preserving DFS tie order.
 */
#define WORKGROUP_SIZE 64

__kernel void mspell_biolith_rtree_search(
    __global const long *targets,
    __global const long *bounds,
    __global const int *leafBiomeIds,
    const int leafCount,
    const int queryCount,
    __global long *output)
{
    const int q = (int)get_group_id(0);
    const int lane = (int)get_local_id(0);
    if (q >= queryCount) return;

    const int targetBase = q * 7;
    long target[7];
    for (int axis = 0; axis < 7; ++axis) target[axis] = targets[targetBase + axis];

    long bestDistance = LONG_MAX;
    long secondDistance = LONG_MAX;
    int bestIndex = -1;
    int secondIndex = -1;
    int bestBiome = -1;
    int secondBiome = -1;

    // Preserve the original R-tree's strict distance comparisons inside each lane. The lane's
    // leaves are visited in increasing DFS index, so ties retain the earliest leaf in that lane.
    for (int leaf = lane; leaf < leafCount; leaf += WORKGROUP_SIZE) {
        const int base = leaf * 14;
        long distance = 0L;
        for (int axis = 0; axis < 7; ++axis) {
            long minValue = bounds[base + axis * 2];
            long maxValue = bounds[base + axis * 2 + 1];
            long delta = target[axis] < minValue ? minValue - target[axis]
                       : target[axis] > maxValue ? target[axis] - maxValue : 0L;
            distance += delta * delta;
        }

        const int biome = leafBiomeIds[leaf];
        if (secondDistance > distance) {
            if (bestDistance > distance) {
                if (biome != bestBiome) {
                    secondDistance = bestDistance;
                    secondIndex = bestIndex;
                    secondBiome = bestBiome;
                }
                bestDistance = distance;
                bestIndex = leaf;
                bestBiome = biome;
            } else if (biome != bestBiome) {
                secondDistance = distance;
                secondIndex = leaf;
                secondBiome = biome;
            }
        }
    }

    __local long laneBestDistance[WORKGROUP_SIZE];
    __local long laneSecondDistance[WORKGROUP_SIZE];
    __local int laneBestIndex[WORKGROUP_SIZE];
    __local int laneSecondIndex[WORKGROUP_SIZE];
    __local int laneBestBiome[WORKGROUP_SIZE];
    __local int laneSecondBiome[WORKGROUP_SIZE];
    laneBestDistance[lane] = bestDistance;
    laneSecondDistance[lane] = secondDistance;
    laneBestIndex[lane] = bestIndex;
    laneSecondIndex[lane] = secondIndex;
    laneBestBiome[lane] = bestBiome;
    laneSecondBiome[lane] = secondBiome;

    for (int stride = WORKGROUP_SIZE / 2; stride > 0; stride >>= 1) {
        barrier(CLK_LOCAL_MEM_FENCE);
        if (lane < stride) {
            int indices[4] = {
                laneBestIndex[lane], laneSecondIndex[lane],
                laneBestIndex[lane + stride], laneSecondIndex[lane + stride]
            };
            long distances[4] = {
                laneBestDistance[lane], laneSecondDistance[lane],
                laneBestDistance[lane + stride], laneSecondDistance[lane + stride]
            };
            int biomes[4] = {
                laneBestBiome[lane], laneSecondBiome[lane],
                laneBestBiome[lane + stride], laneSecondBiome[lane + stride]
            };

            int bestPick = -1;
            for (int i = 0; i < 4; ++i) {
                if (indices[i] < 0) continue;
                if (bestPick < 0 || distances[i] < distances[bestPick]
                        || (distances[i] == distances[bestPick] && indices[i] < indices[bestPick])) {
                    bestPick = i;
                }
            }

            int secondPick = -1;
            if (bestPick >= 0) {
                for (int i = 0; i < 4; ++i) {
                    if (indices[i] < 0 || biomes[i] == biomes[bestPick]) continue;
                    if (secondPick < 0 || distances[i] < distances[secondPick]
                            || (distances[i] == distances[secondPick] && indices[i] < indices[secondPick])) {
                        secondPick = i;
                    }
                }
            }

            laneBestIndex[lane] = bestPick < 0 ? -1 : indices[bestPick];
            laneBestDistance[lane] = bestPick < 0 ? LONG_MAX : distances[bestPick];
            laneBestBiome[lane] = bestPick < 0 ? -1 : biomes[bestPick];
            laneSecondIndex[lane] = secondPick < 0 ? -1 : indices[secondPick];
            laneSecondDistance[lane] = secondPick < 0 ? LONG_MAX : distances[secondPick];
            laneSecondBiome[lane] = secondPick < 0 ? -1 : biomes[secondPick];
        }
    }
    barrier(CLK_LOCAL_MEM_FENCE);

    if (lane == 0) {
        const int outBase = q * 4;
        output[outBase + 0] = (long)laneBestIndex[0];
        output[outBase + 1] = (long)laneSecondIndex[0];
        output[outBase + 2] = laneBestDistance[0];
        output[outBase + 3] = laneSecondDistance[0];
    }
}
