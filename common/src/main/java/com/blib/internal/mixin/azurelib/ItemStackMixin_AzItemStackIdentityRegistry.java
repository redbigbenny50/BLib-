package com.blib.internal.mixin.azurelib;

import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Intentionally empty. Identity items must not get an animation id ({@code AZ_ID}) when a stack is constructed, or no
 * two stacks would ever be equal; ids are handed out only while an item is equipped - see
 * {@link com.blib.internal.common.util.AzItemIdentity}. The class stays so the mixin config is unchanged.
 */
@Mixin(ItemStack.class)
public class ItemStackMixin_AzItemStackIdentityRegistry {}
