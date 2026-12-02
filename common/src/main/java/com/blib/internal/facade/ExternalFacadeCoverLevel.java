package com.blib.internal.facade;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;

/** Every level carries its facade covers on other mods' pipes (added by MixinLevel_ExternalFacadeCovers). */
@ApiStatus.Internal
public interface ExternalFacadeCoverLevel {

    @Nullable
    ExternalFacadeCovers.Store blib$getExternalFacadeCovers();

    void blib$setExternalFacadeCovers(ExternalFacadeCovers.Store store);
}
