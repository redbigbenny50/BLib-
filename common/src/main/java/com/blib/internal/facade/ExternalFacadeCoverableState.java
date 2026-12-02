package com.blib.internal.facade;

import org.jetbrains.annotations.ApiStatus;

/** Every block state answers, from one stored byte, whether it is another mod's pipe a facade may cover. */
@ApiStatus.Internal
public interface ExternalFacadeCoverableState {

    boolean blib$isExternalCoverable();
}
