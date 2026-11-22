package com.blib.api.common.block.v1.facade;

/**
 * A block that can hold a facade cover: avp_human's pipes and cables. It declares {@link FacadeCover#COVER} in its
 * block states and gives itself a {@link FacadeCoverHolder} block entity whenever covered; see {@link FacadeCover} for
 * the calls to route. BLib then handles placing a cover, disguising it, breaking it off first, and drawing it.
 * <p>
 * Right-clicking a placed facade with a coverable block's item puts that block INSIDE the facade, keeping the facade's
 * shape and disguise ({@link FacadeBlock}).
 * </p>
 */
public interface FacadeCoverable {}
