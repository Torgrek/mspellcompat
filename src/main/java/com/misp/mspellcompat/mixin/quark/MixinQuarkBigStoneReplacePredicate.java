package com.misp.mspellcompat.mixin.quark;

import com.misp.mspellcompat.compat.quark.QuarkBlockReplacePredicate;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.function.BiPredicate;

/** Optimizes Quark 4.1-491's per-block stone replacement predicate. */
@Pseudo
@Mixin(targets = "org.violetmoon.quark.content.world.module.BigStoneClustersModule", remap = false)
public abstract class MixinQuarkBigStoneReplacePredicate {
    @Shadow
    public static List<String> blocksToReplace;

    @Shadow
    public static BiPredicate<Level, Block> blockReplacePredicate;

    @Inject(
            method = "configChanged(Lorg/violetmoon/zeta/event/load/ZConfigChanged;)V",
            at = @At("RETURN"),
            remap = false,
            require = 0
    )
    private void mspell$installLookupPredicate(@Coerce Object event, CallbackInfo ci) {
        blockReplacePredicate = QuarkBlockReplacePredicate.fromConfig(blocksToReplace);
    }
}
