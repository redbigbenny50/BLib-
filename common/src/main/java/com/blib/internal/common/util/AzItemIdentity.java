package com.blib.internal.common.util;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.UUID;

import com.blib.api.client.animation.v1.identity.AzIdentityRegistry;
import com.blib.mod.common.registry.init.BLibDataComponents;

/**
 * When an AzureLib identity item carries its animation id ({@code AZ_ID}): only while equipped on a living entity.
 * Everywhere else (inventory, any open container screen, dropped) it loses the id, so identical items stack again
 * and share one animator per item (see ItemStackMixin_AzItemAnimatorCache).
 */
public final class AzItemIdentity {

    private AzItemIdentity() {}

    public static boolean isIdentityItem(ItemStack stack) {
        return !stack.isEmpty() && AzIdentityRegistry.hasIdentity(stack.getItem());
    }

    /** Gives an equipped identity item its own id if it has none. */
    public static void ensure(ItemStack stack) {
        if (isIdentityItem(stack) && !stack.has(BLibDataComponents.AZ_ID.get())) {
            stack.set(BLibDataComponents.AZ_ID.get(), UUID.randomUUID());
        }
    }

    /** Takes the id off an identity item that is not in use, so it is equal to every other copy of itself again. */
    public static void strip(ItemStack stack) {
        if (isIdentityItem(stack) && stack.has(BLibDataComponents.AZ_ID.get())) {
            stack.remove(BLibDataComponents.AZ_ID.get());
        }
    }

    /** Server side, once per tick for every living entity. */
    public static void tick(LivingEntity entity) {
        if (entity instanceof Player player) {
            tickPlayer(player);
            return;
        }
        for (var slot : EquipmentSlot.values()) {
            ensure(entity.getItemBySlot(slot));
        }
    }

    private static void tickPlayer(Player player) {
        var inventory = player.getInventory();
        // A container screen (chest, storage terminal, machine) is open: nothing is in use, so nothing keeps an id.
        // A held stack moved straight from the hotbar into storage then goes in clean.
        var screenOpen = player.containerMenu != player.inventoryMenu;

        for (int i = 0; i < inventory.items.size(); i++) {
            var stack = inventory.items.get(i);
            if (i == inventory.selected && !screenOpen) {
                ensure(stack);
            } else {
                strip(stack);
            }
        }
        for (var stack : inventory.offhand) {
            if (screenOpen) {
                strip(stack);
            } else {
                ensure(stack);
            }
        }
        for (var stack : inventory.armor) {
            ensure(stack);
        }
        strip(player.containerMenu.getCarried());
    }
}
