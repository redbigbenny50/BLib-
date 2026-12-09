package com.blib.internal.client.animation.molang.functions;

import com.blib.internal.client.animation.molang.AzMolangQueryContext;
import com.blib.internal.common.molang.MolangArray;
import com.blib.internal.common.molang.MolangQueryContext;
import com.blib.internal.common.molang.math.IValue;
import com.blib.internal.common.molang.runtime.MolangObjectValue;
import com.blib.internal.common.molang.runtime.MolangSlot;

/**
 * {@code query.get_nearby_entities(radius[, 'entity_id'])}: living entities within {@code radius} blocks (capped at
 * {@value AzMolangQueryContext#MAX_NEARBY_RADIUS}), nearest first, including the entity itself. Scans the level on
 * every call, so store the result in a {@code temp.*} instead of calling it repeatedly.
 */
public class GetNearbyEntities extends AzQueryFunction implements MolangObjectValue {

    public GetNearbyEntities(IValue[] values, String name) throws Exception {
        super(values, name);
    }

    @Override
    public int getRequiredArguments() {
        return 1;
    }

    @Override
    protected double evaluate(AzMolangQueryContext context) {
        return 0;
    }

    @Override
    public void evaluate(MolangSlot out) {
        if (!(MolangQueryContext.current() instanceof AzMolangQueryContext context)) {
            out.setObject(MolangArray.EMPTY);
            return;
        }

        out.setObject(context.nearbyEntities(getArg(0), stringArg(1), true));
    }
}
