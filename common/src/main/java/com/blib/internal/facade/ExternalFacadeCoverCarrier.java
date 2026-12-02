package com.blib.internal.facade;

import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.ApiStatus;

import java.util.Map;

import com.blib.api.common.block.v1.facade.FacadeCover;

/**
 * Something that carries facade covers of other mods' pipes while it moves them: a piston's moving block (one cover, at
 * {@link BlockPos#ZERO}), a Create contraption (covers by their position inside it).
 */
@ApiStatus.Internal
public interface ExternalFacadeCoverCarrier {

    Map<BlockPos, FacadeCover> blib$carriedCovers();
}
