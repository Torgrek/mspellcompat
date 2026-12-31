package net.minecraft.world.level.biome;

import com.misp.mspellcompat.mixin.biolith.MixinBiolithClimateRTreeNodeDistance;

public final class Climate {
    public static final class Parameter {
        private final long min, max;
        public Parameter(long min, long max) { this.min = min; this.max = max; }
        public long min() { return min; }
        public long max() { return max; }
    }

    public static final class TargetPoint {
        private final long[] values;
        public TargetPoint(long[] values) {
            if (values == null || values.length < 6) throw new IllegalArgumentException("six climate values required");
            this.values = values.clone();
        }
        public long temperature() { return values[0]; }
        public long humidity() { return values[1]; }
        public long continentalness() { return values[2]; }
        public long erosion() { return values[3]; }
        public long depth() { return values[4]; }
        public long weirdness() { return values[5]; }
        public long[] values() { return values.clone(); }
    }

    public static final class Sampler {
        private final boolean constant;
        public Sampler() { this(false); }
        public Sampler(boolean constant) { this.constant = constant; }
        public TargetPoint sample(int x, int y, int z) {
            if (constant) return new TargetPoint(new long[]{1, 2, 3, 4, 5, 6, 0});
            return new TargetPoint(new long[]{x * 11L, y * 13L, z * 17L,
                    (x + y) * 3L, (y + z) * 5L, (x + z) * 7L, 0});
        }
    }

    public static final class RTree {
        private final Node root;
        public RTree(Node root) { this.root = root; }
        public abstract static class Node implements MixinBiolithClimateRTreeNodeDistance {
            private final Parameter[] parameterSpace;
            protected Node(Parameter[] parameterSpace) { this.parameterSpace = parameterSpace; }
            @Override public long mspell$distance(long[] target) {
                long sum = 0;
                for (int i = 0; i < 7; i++) {
                    long delta = target[i] < parameterSpace[i].min() ? parameterSpace[i].min() - target[i]
                            : target[i] > parameterSpace[i].max() ? target[i] - parameterSpace[i].max() : 0;
                    sum += delta * delta;
                }
                return sum;
            }
        }
        public static final class SubTree extends Node {
            private final Node[] children;
            public SubTree(Parameter[] parameters, Node... children) { super(parameters); this.children = children; }
        }
        public static final class Leaf extends Node {
            public Leaf(Parameter[] parameters) { super(parameters); }
        }
    }
}
