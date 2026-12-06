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

    /** Dec 6 - the light of our own pipes' covers in this level ({@link FacadeCoverLights}), or null when none yet. */
    java.util.concurrent.@Nullable ConcurrentHashMap<Long, FacadeCoverLights.Entry> blib$getFacadeCoverLights();

    /** Makes that table if it is not there, and returns it. */
    java.util.concurrent.ConcurrentHashMap<Long, FacadeCoverLights.Entry> blib$makeFacadeCoverLights();
}
