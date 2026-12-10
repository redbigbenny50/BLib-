package com.blib.api.common.inventory.v1;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;

/**
 * Saving and loading item slots without losing items from a mod that is not installed.
 * <p>
 * Vanilla's loaders turn an item they cannot read (its mod removed, or one of its components) into an empty slot, and
 * the next save deletes it for good. These keep each such entry as it was, in a list the owner holds, and write it back
 * on every save, so the item returns if the mod does. Unread entries are never shown, counted or dropped.
 * <p>
 * The owner keeps one {@link ListTag} per inventory for the unread entries, starts it empty and passes it to both
 * calls. Saved slots carry their index, so a container's fixed-purpose slots come back where they were.
 */
public final class UnreadItems {

    /** Where unread entries go next to a vanilla "Items" list. */
    public static final String KEY = "BLibUnreadItems";

    private static final String SLOT = "Slot";

    private UnreadItems() {}

    /**
     * Like {@link ContainerHelper#loadAllItems}, keeping unreadable entries in {@code unread}. An entry kept from an
     * earlier load that can now be read goes back to its slot, or to the first empty slot if that one is taken.
     */
    public static void loadAllItems(
        CompoundTag tag,
        NonNullList<ItemStack> items,
        HolderLookup.Provider registries,
        ListTag unread
    ) {
        unread.clear();
        var list = tag.getList("Items", Tag.TAG_COMPOUND);

        for (var i = 0; i < list.size(); i++) {
            var entry = list.getCompound(i);
            var slot = entry.getByte(SLOT) & 255;

            if (slot < items.size()) {
                var parsed = ItemStack.parse(registries, entry);

                if (parsed.isPresent()) {
                    items.set(slot, parsed.get());
                } else {
                    unread.add(entry.copy());
                }
            }
        }

        var kept = tag.getList(KEY, Tag.TAG_COMPOUND);

        for (var i = 0; i < kept.size(); i++) {
            var entry = kept.getCompound(i);
            var parsed = ItemStack.parse(registries, entry);

            if (parsed.isEmpty()) {
                unread.add(entry.copy());
                continue;
            }

            var slot = entry.getByte(SLOT) & 255;
            var target = slot < items.size() && items.get(slot).isEmpty() ? slot : firstEmpty(items);

            if (target < 0) {
                unread.add(entry.copy());
            } else {
                items.set(target, parsed.get());
            }
        }
    }

    /** Like {@link ContainerHelper#saveAllItems}, then writes the unread entries under {@link #KEY}. */
    public static CompoundTag saveAllItems(
        CompoundTag tag,
        NonNullList<ItemStack> items,
        boolean alwaysPutTag,
        HolderLookup.Provider registries,
        ListTag unread
    ) {
        ContainerHelper.saveAllItems(tag, items, alwaysPutTag, registries);

        if (!unread.isEmpty()) {
            tag.put(KEY, unread.copy());
        }

        return tag;
    }

    /**
     * Writes a container as one list: each item with its slot index, then the unread entries. Read it back with
     * {@link #loadContainer}.
     */
    public static ListTag saveContainer(Container container, HolderLookup.Provider registries, ListTag unread) {
        var list = new ListTag();

        for (var slot = 0; slot < container.getContainerSize(); slot++) {
            var stack = container.getItem(slot);

            if (!stack.isEmpty()) {
                var entry = new CompoundTag();
                entry.putByte(SLOT, (byte) slot);
                list.add(stack.save(registries, entry));
            }
        }

        for (var entry : unread) {
            list.add(entry.copy());
        }

        return list;
    }

    /**
     * Reads a list written by {@link #saveContainer}, or by {@link net.minecraft.world.SimpleContainer#createTag},
     * which has no slot indices. The container is emptied first. An item with a slot index goes back to that slot; one
     * without (or whose slot is taken) goes to the first empty slot that {@link Container#canPlaceItem accepts} it,
     * then to any empty slot. Each stack is set whole, never merged with another, and unreadable entries go to
     * {@code unread}.
     */
    public static void loadContainer(Container container, ListTag list, HolderLookup.Provider registries, ListTag unread) {
        unread.clear();
        container.clearContent();

        var size = container.getContainerSize();
        var pending = new java.util.ArrayList<ItemStack>();
        var pendingTags = new java.util.ArrayList<CompoundTag>();

        for (var i = 0; i < list.size(); i++) {
            var entry = list.getCompound(i);
            var parsed = ItemStack.parse(registries, entry);

            if (parsed.isEmpty()) {
                unread.add(entry.copy());
                continue;
            }

            var slot = entry.contains(SLOT, Tag.TAG_ANY_NUMERIC) ? entry.getByte(SLOT) & 255 : -1;

            if (slot >= 0 && slot < size && container.getItem(slot).isEmpty()) {
                container.setItem(slot, parsed.get());
            } else {
                pending.add(parsed.get());
                pendingTags.add(entry);
            }
        }

        for (var i = 0; i < pending.size(); i++) {
            var stack = pending.get(i);
            var target = -1;

            for (var slot = 0; slot < size && target < 0; slot++) {
                if (container.getItem(slot).isEmpty() && container.canPlaceItem(slot, stack)) {
                    target = slot;
                }
            }

            for (var slot = 0; slot < size && target < 0; slot++) {
                if (container.getItem(slot).isEmpty()) {
                    target = slot;
                }
            }

            if (target < 0) {
                // No room: keep it rather than lose it.
                unread.add(pendingTags.get(i).copy());
            } else {
                container.setItem(target, stack);
            }
        }
    }

    private static int firstEmpty(NonNullList<ItemStack> items) {
        for (var slot = 0; slot < items.size(); slot++) {
            if (items.get(slot).isEmpty()) {
                return slot;
            }
        }

        return -1;
    }

    /**
     * Carries a block entity's kept removed-mod entries into the item it drops, in its custom data. Breaking a machine
     * used to write only the readable stacks into the item, so those entries were lost. Each list goes under its own
     * name; empty lists are left out, and nothing is written when all are empty. The block's loot table must copy
     * {@code minecraft:custom_data}.
     */
    public static void carry(
        net.minecraft.core.component.DataComponentMap.Builder components,
        java.util.Map<String, ? extends Tag> named
    ) {
        var lists = new CompoundTag();

        named.forEach((name, tag) -> {
            if (
                tag != null && !(tag instanceof ListTag list && list.isEmpty()) && !(tag instanceof CompoundTag compound && compound
                    .isEmpty())
            ) {
                lists.put(name, tag.copy());
            }
        });

        if (lists.isEmpty()) {
            return;
        }

        var data = new CompoundTag();
        data.put(KEY, lists);
        components.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(data));
    }

    /**
     * Reads back a list written by {@link #carry} into {@code into} (cleared first). Pass the placed item's custom data
     * ({@code input.get(DataComponents.CUSTOM_DATA)} in applyImplicitComponents).
     */
    public static void restore(
        net.minecraft.world.item.component.@org.jetbrains.annotations.Nullable CustomData customData,
        String name,
        ListTag into
    ) {
        var tag = restoreTag(customData, name);

        into.clear();

        if (tag instanceof ListTag list) {
            for (var entry : list) {
                into.add(entry.copy());
            }
        }
    }

    /** Reads back any tag written by {@link #carry} under {@code name}, or null. */
    public static @org.jetbrains.annotations.Nullable Tag restoreTag(
        net.minecraft.world.item.component.@org.jetbrains.annotations.Nullable CustomData customData,
        String name
    ) {
        if (customData == null) {
            return null;
        }

        var lists = customData.copyTag().getCompound(KEY);
        return lists.contains(name) ? lists.get(name).copy() : null;
    }
}
