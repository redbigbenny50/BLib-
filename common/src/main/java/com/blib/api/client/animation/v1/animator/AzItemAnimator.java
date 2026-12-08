package com.blib.api.client.animation.v1.animator;

import net.minecraft.world.item.ItemStack;

import java.util.UUID;
import java.util.function.DoubleSupplier;

import com.blib.internal.client.animation.molang.AzMolangQueryContext;
import com.blib.internal.client.render.util.RenderUtil;
import com.blib.internal.common.molang.MolangQueries;
import com.blib.internal.common.molang.MolangVariableRef;

/**
 * Base animator for {@link ItemStack}s. Subclasses register tracks and supply the animation location.
 */
/*
 * Queries are bound through MolangVariableRef to suppliers created once, so there is no per-frame garbage.
 */
public abstract class AzItemAnimator extends AzAnimator<UUID, ItemStack> {

    private static final MolangVariableRef ITEM_CURRENT_DURABILITY_REF = new MolangVariableRef(
        MolangQueries.ITEM_CURRENT_DURABILITY
    );

    private static final MolangVariableRef ITEM_IS_ENCHANTED_REF = new MolangVariableRef(
        MolangQueries.ITEM_IS_ENCHANTED
    );

    private static final MolangVariableRef MAX_DURABILITY_REF = new MolangVariableRef(MolangQueries.MAX_DURABILITY);

    private static final MolangVariableRef REMAINING_DURABILITY_REF = new MolangVariableRef(
        MolangQueries.REMAINING_DURABILITY
    );

    /*
     * The stack currently being animated. The suppliers below are created once and read this field instead of capturing
     * the stack in new lambdas every frame; see AzEntityAnimator for the same pattern.
     */
    private ItemStack currentStack;

    private final DoubleSupplier currentDurabilitySupplier = () -> {
        int maxDamage = currentStack.getMaxDamage();

        // Non-damageable items have a max damage of 0; dividing would feed NaN into the bone transforms.
        return maxDamage <= 0 ? 0 : currentStack.getDamageValue() / (float) maxDamage;
    };

    private final DoubleSupplier isEnchantedSupplier = () -> RenderUtil.booleanToFloat(currentStack.isEnchanted());

    private final DoubleSupplier maxDurabilitySupplier = () -> currentStack.getMaxDamage();

    private final DoubleSupplier remainingDurabilitySupplier = () -> {
        int maxDamage = currentStack.getMaxDamage();
        return maxDamage <= 0 ? 0 : maxDamage - currentStack.getDamageValue();
    };

    protected AzItemAnimator() {
        super();
    }

    protected AzItemAnimator(AzAnimatorConfig config) {
        super(config);
    }

    @Override
    protected void applyMolangQueries(ItemStack animatable, double animTime, float partialTicks) {
        super.applyMolangQueries(animatable, animTime, partialTicks);

        this.currentStack = animatable;

        // Like a Bedrock attachable, entity queries answer for whoever is holding the
        // item, if anyone (recorded by MixinItemRenderer for the length of the render).
        var holder = AzMolangQueryContext.INSTANCE.itemHolder();

        if (holder != null) {
            AzMolangQueryContext.INSTANCE.bind(holder, partialTicks);
        }

        ITEM_CURRENT_DURABILITY_REF.setMemoized(currentDurabilitySupplier);
        ITEM_IS_ENCHANTED_REF.setMemoized(isEnchantedSupplier);
        MAX_DURABILITY_REF.setMemoized(maxDurabilitySupplier);
        REMAINING_DURABILITY_REF.setMemoized(remainingDurabilitySupplier);
    }
}
