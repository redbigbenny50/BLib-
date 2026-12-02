package com.blib.internal.mixin;

import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;
import com.blib.internal.facade.ExternalFacadeCoverLevel;

/** Dec 1 - each level holds its facade covers on other mods' pipes, so finding them is a field read. */
@Mixin(Level.class)
public abstract class MixinLevel_ExternalFacadeCovers implements ExternalFacadeCoverLevel {

    @Unique
    private volatile ExternalFacadeCovers.@Nullable Store blib$externalFacadeCovers;

    @Override
    public ExternalFacadeCovers.@Nullable Store blib$getExternalFacadeCovers() {
        return blib$externalFacadeCovers;
    }

    @Override
    public void blib$setExternalFacadeCovers(ExternalFacadeCovers.Store store) {
        blib$externalFacadeCovers = store;
    }
}
