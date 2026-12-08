package com.blib.internal.common.molang.runtime;

import com.blib.internal.common.molang.MolangArray;
import com.blib.internal.common.molang.expressions.MolangObjectVariable;
import com.blib.internal.common.molang.math.IValue;

/**
 * {@code for_each(variable, array, expression)}: assigns each element to the {@code temp.*} or {@code variable.*} in
 * turn and evaluates the expression. {@code break} and {@code continue} work as in {@link MolangLoop}; a non-array
 * iterates zero times, and at most {@value MolangLoop#MAX_ITERATIONS} elements are visited. Evaluates to 0.
 */
public final class MolangForEach implements IValue {

    private final MolangObjectVariable variable;

    private IValue array;

    private IValue body;

    private final MolangFrame frame;

    private final MolangSlot arraySlot = new MolangSlot();

    public MolangForEach(MolangObjectVariable variable, IValue array, IValue body, MolangFrame frame) {
        this.variable = variable;
        this.array = array;
        this.body = body;
        this.frame = frame;
    }

    @Override
    public double get() {
        MolangSlot.evaluate(array, arraySlot);
        MolangArray elements = arraySlot.array();
        arraySlot.clear();

        if (elements == null) {
            return 0;
        }

        var count = Math.min(elements.size(), MolangLoop.MAX_ITERATIONS);

        for (int i = 0; i < count; i++) {
            variable.setObject(elements.get(i));
            body.get();

            if (frame.signal == MolangFrame.BREAK) {
                frame.signal = MolangFrame.NONE;
                break;
            }

            if (frame.signal == MolangFrame.CONTINUE) {
                frame.signal = MolangFrame.NONE;
                continue;
            }

            if (frame.signal == MolangFrame.RETURN) {
                break;
            }
        }

        return 0;
    }

    @Override
    public IValue simplify() {
        this.array = array.simplify();
        this.body = body.simplify();
        return this;
    }

    @Override
    public String toString() {
        return "for_each(" + variable + ", " + array + ", " + body + ")";
    }
}
