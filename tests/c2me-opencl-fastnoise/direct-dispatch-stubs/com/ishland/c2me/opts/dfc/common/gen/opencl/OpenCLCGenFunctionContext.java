package com.ishland.c2me.opts.dfc.common.gen.opencl;
import com.ishland.c2me.opts.dfc.common.ast.AstNode;
import com.ishland.c2me.opts.dfc.common.gen.meta.ValuesMethodDefF64;
public final class OpenCLCGenFunctionContext {
    private final OpenCLCGenContext global = new OpenCLCGenContext();
    private int index;
    public ValuesMethodDefF64 newVarF64(AstNode node) { return new ValuesMethodDefF64(new ValuesMethodDefF64.AstRef("coord" + index++)); }
    public String getDelegateVar(ValuesMethodDefF64 var) { return var.ref.text; }
    public OpenCLCGenContext getGlobalContext() { return global; }
}
