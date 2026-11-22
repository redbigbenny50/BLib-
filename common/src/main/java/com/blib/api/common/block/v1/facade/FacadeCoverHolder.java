package com.blib.api.common.block.v1.facade;

/**
 * A block entity that can carry a {@link FacadeCover} (a pipe or cable that holds a facade). It owns the cover object
 * and saves, loads and syncs it through {@link FacadeCover#save}, {@link FacadeCover#load} and
 * {@link FacadeCover#writeClient}.
 */
public interface FacadeCoverHolder {

    FacadeCover getFacadeCover();
}
