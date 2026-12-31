package com.misp.mspellcompat.compat.c2me;

import com.ishland.c2me.opts.dfc.common.ast.integration.lithostitched.misc.GenericFastNoiseNode;
import com.ishland.c2me.opts.dfc.common.gen.opencl.OpenCLCGenFunctionContext;

public final class DirectFastNoiseDispatchTest {
    public static void main(String[] args) throws Throwable {
        if (OpenCLFastNoiseCompat.tryEmitDirect(null, null, "unused") != null) {
            throw new AssertionError("null node must fall through to C2ME dispatch");
        }
        if (OpenCLFastNoiseCompat.tryEmitDirect(new Object(), new Object(), "unused") != null) {
            throw new AssertionError("unrelated AST type must fall through to C2ME dispatch");
        }

        OpenCLCGenFunctionContext context = new OpenCLCGenFunctionContext();
        String generated = OpenCLFastNoiseCompat.tryEmitDirect(new GenericFastNoiseNode(), context, "result");
        if (generated == null || !generated.contains("result = (double)mspell_fnl_node_")) {
            throw new AssertionError("FastNoise node was not directly emitted: " + generated);
        }
        if (!context.getGlobalContext().appended.toString().contains("mspell_fnl_open_simplex2")) {
            throw new AssertionError("FastNoise helper source was not attached to the OpenCL context");
        }
        System.out.println("DirectFastNoiseDispatchTest: direct target dispatch and non-target pass-through passed");
    }
}
