package net.minecraft.world.level.biome;

import com.misp.mspellcompat.mixin.biolith.MixinBiolithClimateRTreeNodeDistance;
import net.minecraft.core.Holder;

import java.util.Arrays;

public final class Climate {
    private Climate() {
    }

    public record TargetPoint(long temperature, long humidity, long continentalness,
                              long erosion, long depth, long weirdness) {
        public long[] toParameterArray() {
            return new long[]{temperature, humidity, continentalness, erosion, depth, weirdness, 0L};
        }
    }

    public record Parameter(long min, long max) {
        public Parameter {
            if (min > max) throw new IllegalArgumentException("min > max");
        }

        public long distance(long value) {
            long delta = value < min ? min - value : value > max ? value - max : 0L;
            return delta * delta;
        }

        public static Parameter span(Parameter a, Parameter b) {
            return new Parameter(Math.min(a.min, b.min), Math.max(a.max, b.max));
        }
    }

    @FunctionalInterface
    public interface DistanceMetric<T> {
        long distance(RTree.Node<T> node, long[] point);
    }

    public static final class RTree<T> {
        private final Node<T> root;

        public RTree(Node<T> root) {
            this.root = root;
        }

        public static abstract class Node<T> implements MixinBiolithClimateRTreeNodeDistance {
            // Mirrors the actual Minecraft 1.21.1 Climate.RTree.Node layout.
            protected final Parameter[] parameterSpace;

            protected Node(Parameter[] parameterSpace) {
                this.parameterSpace = parameterSpace.clone();
            }

            public long distance(long[] point) {
                long sum = 0L;
                for (int i = 0; i < point.length; i++) sum += parameterSpace[i].distance(point[i]);
                return sum;
            }

            @Override
            public final long mspell$distance(long[] point) {
                return distance(point);
            }
        }

        public static final class SubTree<T> extends Node<T> {
            private final Node<T>[] children;

            @SafeVarargs
            @SuppressWarnings({"varargs", "unchecked"})
            public SubTree(Node<T>... children) {
                super(bounds(children));
                this.children = children;
            }

            private static Parameter[] bounds(Node<?>[] children) {
                if (children.length == 0) throw new IllegalArgumentException("SubTree needs at least one child");
                Parameter[] result = children[0].parameterSpace.clone();
                for (int child = 1; child < children.length; child++) {
                    for (int axis = 0; axis < result.length; axis++) {
                        result[axis] = Parameter.span(result[axis], children[child].parameterSpace[axis]);
                    }
                }
                return result;
            }
        }

        public static final class Leaf<T> extends Node<T> {
            private final T value;

            public Leaf(long[] point, T value) {
                super(pointParameters(point));
                this.value = value;
            }

            private static Parameter[] pointParameters(long[] point) {
                Parameter[] result = new Parameter[point.length];
                for (int i = 0; i < point.length; i++) result[i] = new Parameter(point[i], point[i]);
                return result;
            }

            public T value() {
                return value;
            }
        }
    }
}
