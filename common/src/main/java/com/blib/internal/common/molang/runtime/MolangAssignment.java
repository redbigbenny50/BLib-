package com.blib.internal.common.molang.runtime;

import com.blib.internal.common.molang.expressions.MolangObjectVariable;
import com.blib.internal.common.molang.math.IValue;
import com.blib.internal.common.molang.math.Variable;

/**
 * {@code target = value}: stores the value and evaluates to it, so assignments chain. Never folded at parse time.
 * Objects assigned to {@code temp.*} or {@code variable.*} are shared, not copied; assigning an object to a
 * number-only variable stores 0.
 */
public final class MolangAssignment implements MolangObjectValue {

    private final Variable target;

    private IValue value;

    private final MolangSlot slot = new MolangSlot();

    public MolangAssignment(Variable target, IValue value) {
        this.target = target;
        this.value = value;
    }

    @Override
    public double get() {
        if (value instanceof MolangObjectValue) {
            evaluate(slot);
            var result = slot.number();
            slot.clear();
            return result;
        }

        var result = value.get();
        target.set(result);
        return result;
    }

    @Override
    public void evaluate(MolangSlot out) {
        MolangSlot.evaluate(value, out);

        if (!out.isObject()) {
            target.set(out.number());
        } else if (target instanceof MolangObjectVariable objectVariable) {
            objectVariable.setObject(out.object());
        } else {
            target.set(0);
        }
    }

    @Override
    public IValue simplify() {
        this.value = value.simplify();
        return this;
    }

    public Variable target() {
        return target;
    }

    @Override
    public String toString() {
        return target.getName() + " = " + value;
    }
}
