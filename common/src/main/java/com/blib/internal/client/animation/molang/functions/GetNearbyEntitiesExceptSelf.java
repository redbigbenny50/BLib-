package com.blib.internal.client.animation.molang.functions;

import com.blib.internal.client.animation.molang.AzMolangQueryContext;
import com.blib.internal.common.molang.MolangArray;
import com.blib.internal.common.molang.MolangQueryContext;
import com.blib.internal.common.molang.math.IValue;
import com.blib.internal.common.molang.runtime.MolangObjectValue;
import com.blib.internal.common.molang.runtime.MolangSlot;

/**
 * {@code query.get_nearby_entities_except_self(radius[, 'entity_id'])}: like {@code get_nearby_entities} (radius capped
 * at {@value AzMolangQueryContext#MAX_NEARBY_RADIUS}) but never includes the entity itself. Scans the level on every
 * call, so store the result in a {@code temp.*} instead of calling it repeatedly.
 */
public class GetNearbyEntitiesExceptSelf extends AzQueryFunction implements MolangObjectValue {

    public GetNearbyEntitiesExceptSelf(IValue[] values, String name) throws Exception {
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

        out.setObject(context.nearbyEntities(getArg(0), stringArg(1), false));
    }
}
