package net.minecraft.resources;

public final class ResourceKey<T> {
    private final ResourceLocation location;
    public ResourceKey(String location) { this.location = ResourceLocation.parse(location); }
    public ResourceLocation location() { return location; }
}
