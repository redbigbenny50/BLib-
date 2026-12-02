package com.blib.internal.mixin;

import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Dec 1 - the level behind a pathfinding region, so a covered pipe's shape is found while a mob plans a path. */
@Mixin(PathNavigationRegion.class)
public interface MixinPathNavigationRegion_Accessor {

    @Accessor("level")
    Level blib$getLevel();
}
