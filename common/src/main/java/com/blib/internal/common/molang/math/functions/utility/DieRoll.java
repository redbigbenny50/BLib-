/**
 * This class is a fork of the matching class found in the Geckolib repository. Original source:
 * https://github.com/bernie-g/geckolib Copyright © 2024 Bernie-G. Licensed under the MIT License.
 * https://github.com/bernie-g/geckolib/blob/main/LICENSE
 */
package com.blib.internal.common.molang.math.functions.utility;

import com.blib.internal.common.molang.math.IValue;
import com.blib.internal.common.molang.math.functions.Function;

public class DieRoll extends Function {

    public java.util.Random random;

    public DieRoll(IValue[] values, String name) throws Exception {
        super(values, name);

        this.random = new java.util.Random();
    }

    @Override
    public int getRequiredArguments() {
        return 3;
    }

    @Override
    public double get() {
        // Counted and capped like a Molang loop; the counter used never to move, which froze the render thread.
        var count = (int) Math.min(this.getArg(0), com.blib.internal.common.molang.runtime.MolangLoop.MAX_ITERATIONS);
        var low = this.getArg(1);
        var high = this.getArg(2);
        double total = 0;

        for (var i = 0; i < count; i++) {
            total += low + Math.random() * (high - low);
        }

        return total;
    }
}
