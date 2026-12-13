package com.blib.api.client.animation.v1.identity;

import net.minecraft.world.item.Item;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class AzIdentityRegistry {

    // Concurrent: mods may register from setup threads while the render thread reads it.
    private static final Set<Item> IDENTITY_OF_ITEMS = ConcurrentHashMap.newKeySet();

    public static void register(@NotNull Item first, Item... rest) {
        IDENTITY_OF_ITEMS.add(first);
        IDENTITY_OF_ITEMS.addAll(Arrays.asList(rest));
    }

    public static boolean hasIdentity(Item item) {
        return IDENTITY_OF_ITEMS.contains(item);
    }
}
