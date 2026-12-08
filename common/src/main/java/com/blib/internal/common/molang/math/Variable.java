/**
 * This class is a fork of the matching class found in the Geckolib repository. Original source:
 * https://github.com/bernie-g/geckolib Copyright © 2024 Bernie-G. Licensed under the MIT License.
 * https://github.com/bernie-g/geckolib/blob/main/LICENSE
 */
package com.blib.internal.common.molang.math;

/**
 * A named value that code can change at runtime; expressions parsed by {@link MathBuilder} read its current value.
 */
public class Variable implements IValue {

    private final String name;

    private double value;

    public Variable(String name, double value) {
        this.name = name;
        this.value = value;
    }

    /**
     * Set the value of this variable
     */
    public void set(double value) {
        this.value = value;
    }

    @Override
    public double get() {
        return this.value;
    }

    public String getName() {
        return name;
    }

    @Override
    public String toString() {
        return this.name;
    }
}
