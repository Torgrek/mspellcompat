package org.spongepowered.asm.mixin.injection.callback;
public class CallbackInfoReturnable<T> {
    private T value;
    public void setReturnValue(T value) { this.value = value; }
    public T getReturnValue() { return value; }
}
