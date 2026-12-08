package com.blib.internal.common.molang.runtime;

import org.jetbrains.annotations.Nullable;

import com.blib.internal.common.molang.MolangArray;
import com.blib.internal.common.molang.math.IValue;

/**
 * A reusable holder for one Molang value (number or object), allocated at compile time so evaluation never allocates.
 * Readers must {@link #clear()} it after taking an object: compiled trees are cached, so a leftover entity would leak
 * its level.
 */
public final class MolangSlot {

    private double number;

    @Nullable
    private Object object;

    /**
     * Evaluates {@code value} into {@code out}: through {@link MolangObjectValue#evaluate} if it can produce objects,
     * otherwise as a plain number.
     */
    public static void evaluate(IValue value, MolangSlot out) {
        if (value instanceof MolangObjectValue objectValue) {
            objectValue.evaluate(out);
        } else {
            out.setNumber(value.get());
        }
    }

    public void setNumber(double value) {
        this.number = value;
        this.object = null;
    }

    /**
     * Stores {@code value}. Boxed numbers are stored as numbers and {@code null} as 0, so a slot only ever holds an
     * object for genuinely non-numeric values.
     */
    public void setObject(@Nullable Object value) {
        if (value == null) {
            setNumber(0);
        } else if (value instanceof Number boxed) {
            setNumber(boxed.doubleValue());
        } else {
            this.number = 0;
            this.object = value;
        }
    }

    /** Copies another slot's value into this one. */
    public void set(MolangSlot other) {
        this.number = other.number;
        this.object = other.object;
    }

    public boolean isObject() {
        return object != null;
    }

    /**
     * @return the number held, or 0 when the slot holds an object
     */
    public double number() {
        return number;
    }

    /**
     * @return the object held, or {@code null} when the slot holds a number
     */
    public @Nullable Object object() {
        return object;
    }

    /**
     * @return the string held, or {@code null}
     */
    public @Nullable String string() {
        return object instanceof String string ? string : null;
    }

    /**
     * @return the array held, or {@code null}
     */
    public @Nullable MolangArray array() {
        return object instanceof MolangArray array ? array : null;
    }

    /**
     * Drops any object reference. Call once the value has been consumed.
     */
    public void clear() {
        this.number = 0;
        this.object = null;
    }

    @Override
    public String toString() {
        return object == null ? Double.toString(number) : String.valueOf(object);
    }
}
