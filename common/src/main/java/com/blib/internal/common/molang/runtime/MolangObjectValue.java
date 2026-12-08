package com.blib.internal.common.molang.runtime;

import com.blib.internal.common.molang.math.IValue;

/**
 * An expression node that can evaluate to a string, {@link com.blib.internal.common.molang.MolangArray} or entity
 * reference. {@link #get()} returns the number, or 0 for non-numbers; object-aware nodes call {@link #evaluate}. The
 * compiler checks for this interface so numeric-only expressions keep the fast path.
 */
public interface MolangObjectValue extends IValue {

    /**
     * Evaluates this node once, writing the result into {@code out}. Must have the same side effects as {@link #get()}
     * and write {@code out} as its last step.
     */
    void evaluate(MolangSlot out);
}
