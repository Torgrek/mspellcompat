/*
 * Adapted from Biolith's allocation-reduced R-tree search implementation.
 * Original copyright: 2022 TerraformersMC, gniftygnome.
 * Modified for MSpell Compatibility Suite and Biolith 3.0.14 on 2026-12-29.
 * This file is licensed under LGPL-3.0-or-later; see LICENSE-BIOLITH-RTree-Search.txt.
 */

package com.misp.mspellcompat.mixin.biolith;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(targets = "net.minecraft.world.level.biome.Climate$RTree$Node")
public interface MixinBiolithClimateRTreeNodeDistance {
    @Invoker("distance")
    long mspell$distance(long[] point);
}
