#!/usr/bin/env python3
"""Differential-test the 64-lane OpenCL nearest-two reduction against ordered CPU selection."""
import random

LANES = 64
INF = (1 << 63) - 1


def insert(candidate, best, second):
    """Mirror the kernel's strict comparisons for one leaf: (index, distance, biome)."""
    index, distance, biome = candidate
    best_i, best_d, best_b = best
    second_i, second_d, second_b = second
    if second_d > distance:
        if best_d > distance:
            if biome != best_b:
                second = best
            best = candidate
        elif biome != best_b:
            second = candidate
    return best, second


def serial_reference(leaves):
    best = (-1, INF, -1)
    second = (-1, INF, -1)
    for candidate in leaves:
        best, second = insert(candidate, best, second)
    return best, second


def workgroup_reduction(leaves):
    local = []
    for lane in range(LANES):
        best = (-1, INF, -1)
        second = (-1, INF, -1)
        for index in range(lane, len(leaves), LANES):
            best, second = insert(leaves[index], best, second)
        local.append((best, second))

    stride = LANES // 2
    while stride:
        for lane in range(stride):
            candidates = [*local[lane], *local[lane + stride]]
            valid = [item for item in candidates if item[0] >= 0]
            best = min(valid, key=lambda item: (item[1], item[0])) if valid else (-1, INF, -1)
            alternatives = [item for item in valid if item[2] != best[2]] if valid else []
            second = min(alternatives, key=lambda item: (item[1], item[0])) if alternatives else (-1, INF, -1)
            local[lane] = (best, second)
        stride //= 2
    return local[0]


def run():
    rng = random.Random(0xB10117)
    case_count = 0
    sizes = list(range(1, 161)) + [192, 256, 511, 512, 1000, 4097]
    for size in sizes:
        trials = 40 if size <= 160 else 75
        for _ in range(trials):
            # Deliberately small distance/biome domains create frequent ties and duplicate biomes.
            leaves = [(index, rng.randrange(0, 13), rng.randrange(0, 9)) for index in range(size)]
            expected = serial_reference(leaves)
            actual = workgroup_reduction(leaves)
            if actual != expected:
                raise AssertionError(
                    f"reduction mismatch, size={size}: expected={expected}, actual={actual}"
                )
            case_count += 1
    # Include deterministic edge patterns: all one biome, all ties, and one-leaf inputs.
    for size in (1, 2, 63, 64, 65, 128, 129, 1024):
        for kind in ("one-biome", "all-tied"):
            if kind == "one-biome":
                leaves = [(i, i % 7, 0) for i in range(size)]
            else:
                leaves = [(i, 1, i % 3) for i in range(size)]
            assert workgroup_reduction(leaves) == serial_reference(leaves), (size, kind)
            case_count += 1
    print(f"BiolithOpenCLReductionTest: {case_count} randomized/tie/edge cases passed")


if __name__ == "__main__":
    run()
