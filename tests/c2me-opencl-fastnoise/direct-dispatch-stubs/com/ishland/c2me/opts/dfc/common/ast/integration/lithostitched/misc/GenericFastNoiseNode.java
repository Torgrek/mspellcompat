package com.ishland.c2me.opts.dfc.common.ast.integration.lithostitched.misc;
import com.ishland.c2me.opts.dfc.common.ast.AstNode;
public final class GenericFastNoiseNode implements AstNode {
    public final State state = new State();
    public final AstNode inputX = new Leaf();
    public final AstNode inputY = new Leaf();
    public final AstNode inputZ = new Leaf();
    public static final class Leaf implements AstNode {}
    public static final class State {
        public int noise_type() { return 0; }
        public int fractal_type() { return 1; }
        public int octaves() { return 4; }
        public float gain() { return 0.5f; }
        public int seed() { return 1337; }
        public float frequency() { return 0.01f; }
        public int rotation_type_3d() { return 0; }
        public float lacunarity() { return 2.0f; }
        public float weighted_strength() { return 0.0f; }
        public float ping_pong_strength() { return 2.0f; }
    }
}
