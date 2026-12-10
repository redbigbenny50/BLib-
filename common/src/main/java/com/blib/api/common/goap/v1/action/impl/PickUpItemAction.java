package com.blib.api.common.goap.v1.action.impl;

import com.just.ai.goap.action.Action;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;

import com.blib.api.common.inventory.v1.BLibInventoryHolder;

public class PickUpItemAction {

    public static <T extends LivingEntity & BLibInventoryHolder> Action.Signal perform(
        T livingEntityWithInventory,
        ItemEntity itemEntity
    ) {
        if (itemEntity.isRemoved()) {
            return Action.Signal.ABORT;
        }

        var stack = itemEntity.getItem();
        var before = stack.getCount();
        var result = livingEntityWithInventory.getInventory().addItemStack(stack.copy());
        // Only what went in leaves the ground; the rest stays as an item entity instead of being deleted.
        var taken = switch (result) {
            case com.blib.api.common.inventory.v1.BLibInventory.AddResult.Success ignored -> before;
            case com.blib.api.common.inventory.v1.BLibInventory.AddResult.Partial partial -> partial.count();
            default -> 0;
        };

        if (taken <= 0) {
            return Action.Signal.ABORT;
        }

        livingEntityWithInventory.take(itemEntity, taken);

        if (taken >= before) {
            itemEntity.discard();
        } else {
            var remaining = stack.copy();
            remaining.shrink(taken);
            itemEntity.setItem(remaining);
        }

        return Action.Signal.CONTINUE;
    }

    private PickUpItemAction() {
        throw new UnsupportedOperationException();
    }
}
