package com.blib.api.common.inventory.v1;

import com.just.codec.Codec;
import com.just.codec.schema.CodecSchema;
import com.just.core.functional.result.Result;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedSet;
import java.util.Set;
import java.util.function.Predicate;

import com.blib.api.common.codec.v1.BLibCodecs;

public class BLibInventory {

    private static final SequencedSet<?> EMPTY = Collections.unmodifiableSequencedSet(new ObjectLinkedOpenHashSet<>());

    @SuppressWarnings("unchecked")
    private static <T> SequencedSet<T> emptySet() {
        return (SequencedSet<T>) EMPTY;
    }

    public static final Codec<BLibInventory> CODEC = new Codec<>() {

        @Override
        public <T> Result<BLibInventory, T> decode(CodecSchema<T> codecSchema, T input) {
            return codecSchema.getList(input).andThen(consumer -> {
                var listBuilder = new ArrayList<ItemStack>();

                // An item whose mod was removed cannot be read. It is skipped and the rest of the inventory loads, so
                // one unreadable item never fails the whole inventory; the skipped item is lost, as in vanilla.
                consumer.accept(element -> {
                    var result = BLibCodecs.ITEM_STACK.decode(codecSchema, element);
                    if (result.isOk()) {
                        listBuilder.add(result.unwrap());
                    }
                });

                return Result.ok(BLibInventory.fromItemStacks(listBuilder.toArray(ItemStack[]::new)));
            });
        }

        @Override
        public <T> T encode(CodecSchema<T> codecSchema, BLibInventory value) {
            // A stack that fails to encode (one tied to a data-driven registry, like an enchanted item, under plain NBT
            // with no registries) is left out rather than passed on as null, which crashed the save. Owners holding
            // such items save with saveNbt instead, which has the registries.
            var items = Arrays.stream(value.getSerializedItemStacks())
                .filter(Predicate.not(ItemStack::isEmpty))
                .map(stack -> BLibCodecs.ITEM_STACK.encode(codecSchema, stack))
                .filter(java.util.Objects::nonNull);

            return codecSchema.createList(items);
        }
    };

    /**
     * Saves the items as an NBT list with the world's registries, so items whose components point into data-driven
     * registries (enchantments, trims, banner patterns, painting variants) save. {@link #CODEC} with plain NBT can't
     * write those.
     */
    public static net.minecraft.nbt.ListTag saveNbt(BLibInventory value, net.minecraft.core.HolderLookup.Provider registries) {
        var list = new net.minecraft.nbt.ListTag();
        var stacks = value.getSerializedItemStacks();

        for (var slot = 0; slot < stacks.length; slot++) {
            var stack = stacks[slot];

            if (!stack.isEmpty()) {
                // Each stack keeps its slot number, so a layout arranged in a GUI survives a reload.
                var slotTag = new net.minecraft.nbt.CompoundTag();
                slotTag.putInt(SLOT_KEY, slot);
                list.add(stack.save(registries, slotTag));
            }
        }

        return list;
    }

    /** The slot number {@link #saveNbt} stores with each stack. Older saves have none. */
    private static final String SLOT_KEY = "Slot";

    /** A saved slot number above this is treated as damaged data: the stack is kept, but placed after the rest. */
    private static final int MAX_SAVED_SLOT = 4096;

    /**
     * Reads what {@link #saveNbt} (or {@link #CODEC} with plain NBT, in older saves) wrote. Stacks with a slot number
     * come back at that index, with empty slots between them. Older saves without slot numbers load in saved order from
     * slot 0, as they always did. Pass the result to {@link #restoreSlots} to copy it into a live inventory.
     */
    public static BLibInventory loadNbt(net.minecraft.nbt.Tag saved, net.minecraft.core.HolderLookup.Provider registries) {
        var stacks = new ArrayList<ItemStack>();

        if (saved instanceof net.minecraft.nbt.ListTag list) {
            var unslotted = new ArrayList<ItemStack>();

            for (var element : list) {
                // An item whose mod was removed cannot be read: it is skipped (and logged), the rest still loads.
                var parsed = ItemStack.parse(registries, element);

                if (parsed.isEmpty()) {
                    continue;
                }

                var slot = element instanceof net.minecraft.nbt.CompoundTag compound
                    && compound.contains(SLOT_KEY, net.minecraft.nbt.Tag.TAG_ANY_NUMERIC)
                        ? compound.getInt(SLOT_KEY)
                        : -1;

                if (slot < 0 || slot > MAX_SAVED_SLOT) {
                    unslotted.add(parsed.get());
                    continue;
                }

                while (stacks.size() <= slot) {
                    stacks.add(ItemStack.EMPTY);
                }

                if (stacks.get(slot).isEmpty()) {
                    stacks.set(slot, parsed.get());
                } else {
                    unslotted.add(parsed.get());
                }
            }

            // Stacks with no (or a clashing) slot number follow the slotted ones, in saved order.
            stacks.addAll(unslotted);
        }

        return fromItemStacks(stacks.toArray(ItemStack[]::new));
    }

    /**
     * Replaces this inventory's contents with {@code saved} (from {@link #loadNbt}), each stack in the slot it was
     * saved in and never merged. A stack whose slot does not exist here, or is taken, goes in the first empty slot,
     * then through the normal add. For an older save without slot numbers this is the same as filling from slot 0.
     */
    public void restoreSlots(BLibInventory saved) {
        clear();

        var stacks = saved.getSerializedItemStacks();
        var leftovers = new ArrayList<ItemStack>();

        for (var slot = 0; slot < stacks.length; slot++) {
            var stack = stacks[slot];

            if (stack.isEmpty()) {
                continue;
            }

            if (slot < getSize() && isSlotEmpty(slot)) {
                setItemStack(slot, stack);
            } else {
                leftovers.add(stack);
            }
        }

        for (var stack : leftovers) {
            if (!placeInFirstEmptySlot(stack)) {
                addItemStack(stack);
            }
        }
    }

    public static BLibInventory fromItemStacks(ItemStack[] stacks) {
        var inventory = new BLibInventory(stacks.length);
        for (int i = 0; i < stacks.length; i++) {
            var stack = stacks[i];
            if (stack != null && !stack.isEmpty()) {
                inventory.setItemStack(inventory.entries[i], stack.copy());
            }
        }
        return inventory;
    }

    private final Entry[] entries;

    private final SequencedSet<Entry> emptyEntries;

    private final Map<Item, SequencedSet<Entry>> itemToEntriesMap;

    public BLibInventory(int size) {
        this.emptyEntries = new ObjectLinkedOpenHashSet<>();
        this.itemToEntriesMap = new HashMap<>();

        this.entries = new Entry[size];

        for (var i = 0; i < size; i++) {
            entries[i] = new Entry(ItemStack.EMPTY, i);
        }

        Collections.addAll(emptyEntries, entries);
    }

    public AddResult addItem(Item item) {
        return addItem(item, 1);
    }

    public AddResult addItem(Item item, int amount) {
        if (amount <= 0) {
            return AddResult.Success.INSTANCE;
        }

        var inserted = 0;
        var maxStackSize = item.getDefaultMaxStackSize();

        while (amount > 0) {
            var toInsert = Math.min(amount, maxStackSize);
            var result = addItemStack(new ItemStack(item, toInsert));

            if (result instanceof AddResult.Success) {
                inserted += toInsert;
                amount -= toInsert;
            } else if (result instanceof AddResult.Partial(var count)) {
                inserted += count;
                return new AddResult.Partial(inserted);
            } else {
                return inserted > 0
                    ? new AddResult.Partial(inserted)
                    : AddResult.InventoryFull.INSTANCE;
            }
        }

        return AddResult.Success.INSTANCE;
    }

    public AddResult addItemStack(ItemStack incomingStack) {
        if (incomingStack == null || incomingStack.isEmpty()) {
            return AddResult.Success.INSTANCE;
        }

        var remaining = incomingStack.getCount();
        var maxStackSize = incomingStack.getMaxStackSize();

        var matchingEntries = itemToEntriesMap.getOrDefault(incomingStack.getItem(), emptySet());

        // Merge with existing compatible stacks
        for (var entry : matchingEntries) {
            var stack = entry.itemStack;

            if (ItemStack.isSameItemSameComponents(stack, incomingStack)) {
                int canAdd = maxStackSize - stack.getCount();

                if (canAdd > 0) {
                    var toAdd = Math.min(remaining, canAdd);
                    stack.grow(toAdd);
                    remaining -= toAdd;

                    if (remaining <= 0) {
                        return AddResult.Success.INSTANCE;
                    }
                }
            }
        }

        // A list in the set's own order: Set.copyOf's order changes from one run to the next, which scattered items.
        var emptyEntries = java.util.List.copyOf(this.emptyEntries);

        // Insert into empty slots
        for (var entry : emptyEntries) {
            var toInsert = Math.min(remaining, maxStackSize);
            setItemStack(entry, incomingStack.copyWithCount(toInsert));
            remaining -= toInsert;

            if (remaining <= 0) {
                return AddResult.Success.INSTANCE;
            }
        }

        var inserted = incomingStack.getCount() - remaining;

        if (inserted > 0) {
            return new AddResult.Partial(inserted);
        } else {
            return AddResult.InventoryFull.INSTANCE;
        }
    }

    public boolean hasItem(Item item) {
        return hasItem(item, 1);
    }

    public boolean hasItem(Item item, int amount) {
        if (amount <= 0) {
            return true;
        }

        var entries = itemToEntriesMap.getOrDefault(item, emptySet());

        for (var entry : entries) {
            var stack = entry.itemStack;

            if (stack.getItem() == item) {
                amount -= stack.getCount();

                if (amount <= 0) {
                    return true;
                }
            }
        }

        return false;
    }

    public RemoveResult removeItem(Item item) {
        return removeItem(item, 1);
    }

    public RemoveResult removeItem(Item item, int amount) {
        if (amount <= 0) {
            return RemoveResult.Success.INSTANCE;
        }

        // We create a copy here because entry.setItemStack can mutate the inventory.
        var entries = Set.copyOf(itemToEntriesMap.getOrDefault(item, emptySet()));

        if (entries.isEmpty()) {
            return RemoveResult.InventoryEmpty.INSTANCE;
        }

        var removed = 0;

        for (var entry : entries) {
            var stack = entry.itemStack;

            if (stack.getItem() != item) {
                continue;
            }

            var stackCount = stack.getCount();
            var toRemove = Math.min(stackCount, amount);
            shrinkEntryStack(entry, toRemove);
            removed += toRemove;
            amount -= toRemove;

            if (amount <= 0) {
                return RemoveResult.Success.INSTANCE;
            }
        }

        return removed > 0
            ? new RemoveResult.Partial(removed)
            : RemoveResult.InventoryEmpty.INSTANCE;
    }

    public RemoveResult removeItemStack(ItemStack itemStack) {
        if (itemStack == null || itemStack.isEmpty()) {
            return RemoveResult.Success.INSTANCE;
        }

        var remaining = itemStack.getCount();
        var removed = 0;

        var entries = Set.copyOf(itemToEntriesMap.getOrDefault(itemStack.getItem(), emptySet()));

        for (var entry : entries) {
            var stack = entry.itemStack;

            if (ItemStack.isSameItemSameComponents(stack, itemStack)) {
                var toRemove = Math.min(stack.getCount(), remaining);
                shrinkEntryStack(entry, toRemove);
                removed += toRemove;
                remaining -= toRemove;

                if (remaining <= 0) {
                    return RemoveResult.Success.INSTANCE;
                }
            }
        }

        return removed > 0
            ? new RemoveResult.Partial(removed)
            : RemoveResult.InventoryEmpty.INSTANCE;
    }

    public ItemStack removeItemStack(Entry entry) {
        var itemStack = entry.itemStack;
        setItemStack(entry, ItemStack.EMPTY);
        return itemStack;
    }

    public List<Entry> filterEntries(Predicate<Entry> predicate) {
        return Arrays.stream(entries)
            .filter(predicate)
            .toList();
    }

    public List<Entry> filterEntriesByItem(Predicate<Item> predicate) {
        return itemToEntriesMap.entrySet()
            .stream()
            .filter(entry -> predicate.test(entry.getKey()))
            .flatMap(entry -> entry.getValue().stream())
            .toList();
    }

    public List<Entry> filterEntriesByStack(Predicate<ItemStack> predicate) {
        return itemToEntriesMap.values()
            .stream()
            .flatMap(Set::stream)
            .filter(entry -> predicate.test(entry.itemStack))
            .toList();
    }

    public List<Item> filterItems(Predicate<Item> predicate) {
        return itemToEntriesMap.keySet()
            .stream()
            .filter(predicate)
            .toList();
    }

    public SequencedSet<Entry> selectEntries(Item item) {
        return itemToEntriesMap.getOrDefault(item, emptySet());
    }

    public void clear() {
        // Clear all item stacks to ItemStack.EMPTY.
        for (var entry : entries) {
            setItemStack(entry, ItemStack.EMPTY);
        }
    }

    public boolean isSlotEmpty(int slotIndex) {
        if (slotIndex < 0 || slotIndex >= entries.length) {
            throw new IndexOutOfBoundsException("Invalid slot index: " + slotIndex);
        }

        return entries[slotIndex].itemStack.isEmpty();
    }

    public Entry getEntryInSlot(int slotIndex) {
        if (slotIndex < 0 || slotIndex >= entries.length) {
            throw new IndexOutOfBoundsException("Invalid slot index: " + slotIndex);
        }

        return entries[slotIndex];
    }

    public int getSize() {
        return entries.length;
    }

    public ItemStack[] getSerializedItemStacks() {
        var result = new ItemStack[entries.length];

        for (var i = 0; i < entries.length; i++) {
            result[i] = entries[i].copyItemStack();
        }

        return result;
    }

    /**
     * Puts a whole stack in the first empty slot by index, never merging it into another: for restoring a saved
     * inventory, where {@link #addItemStack} would merge split stacks and put items in a different order each load.
     * {@return false} when there is no empty slot.
     */
    public boolean placeInFirstEmptySlot(ItemStack stack) {
        for (var slot = 0; slot < getSize(); slot++) {
            if (isSlotEmpty(slot)) {
                setItemStack(slot, stack);
                return true;
            }
        }

        return false;
    }

    /**
     * The live stack in a slot, not a copy, because container menus edit stacks in place. After changing it, call
     * {@link #setItemStack(int, ItemStack)} for the slot so the item index is rebuilt.
     */
    public ItemStack getItemStack(int slotIndex) {
        return getEntryInSlot(slotIndex).itemStack;
    }

    /**
     * Writes a stack into a slot and re-files it in the item index used by {@link #hasItem}, {@link #selectEntries} and
     * {@link #filterEntriesByItem}. The entry is purged from every bucket first: a stack emptied in place reports air
     * and can't name its old bucket.
     */
    public void setItemStack(int slotIndex, ItemStack newStack) {
        var entry = getEntryInSlot(slotIndex);

        purgeEntryFromItemIndex(entry);
        setItemStack(entry, newStack == null ? ItemStack.EMPTY : newStack);
    }

    /**
     * Removes an entry from every item bucket it appears under, dropping buckets left empty.
     */
    private void purgeEntryFromItemIndex(Entry entry) {
        itemToEntriesMap.values().removeIf(bucket -> {
            bucket.remove(entry);

            return bucket.isEmpty();
        });
    }

    private void shrinkEntryStack(Entry entry, int amount) {
        var stack = entry.itemStack;

        if (stack.isEmpty() || amount <= 0) {
            return;
        }

        // Store the old item before the stack potentially becomes air.
        var oldItem = stack.getItem();

        stack.shrink(amount);

        if (stack.isEmpty()) {
            // Remove the entry from underneath its old item.
            evictEntryForItem(entry, oldItem);
            setItemStack(entry, ItemStack.EMPTY);
        }
    }

    private void setItemStack(Entry entry, ItemStack newStack) {
        var currentItemStack = entry.itemStack;

        if (!currentItemStack.isEmpty()) {
            var currentItem = currentItemStack.getItem();
            // Evict up front in case the item changes; the entry is re-filed below either way.
            evictEntryForItem(entry, currentItem);
        } else {
            emptyEntries.remove(entry);
        }

        entry.itemStack = newStack;

        if (!newStack.isEmpty()) {
            itemToEntriesMap.computeIfAbsent(newStack.getItem(), k -> new ObjectLinkedOpenHashSet<>()).add(entry);
        } else {
            emptyEntries.add(entry);
        }
    }

    private void evictEntryForItem(Entry entry, Item item) {
        itemToEntriesMap.compute(item, ($1, nullableSet) -> {
            if (nullableSet != null) {
                nullableSet.remove(entry);

                if (nullableSet.isEmpty()) {
                    return null;
                }
            }

            return nullableSet;
        });
    }

    public sealed interface AddResult {

        enum Success implements AddResult {
            INSTANCE
        }

        record Partial(int count) implements AddResult {}

        enum InventoryFull implements AddResult {
            INSTANCE
        }
    }

    public sealed interface RemoveResult {

        enum Success implements RemoveResult {
            INSTANCE
        }

        record Partial(int count) implements RemoveResult {}

        enum InventoryEmpty implements RemoveResult {
            INSTANCE
        }
    }

    public class Entry {

        private final int slotIndex;

        private ItemStack itemStack;

        private Entry(ItemStack itemStack, int slotIndex) {
            this.itemStack = itemStack;
            this.slotIndex = slotIndex;
        }

        public <T> @Nullable T get(DataComponentType<T> dataComponentType) {
            return itemStack.get(dataComponentType);
        }

        public BLibInventory getInventory() {
            return BLibInventory.this;
        }

        public Item getItem() {
            return itemStack.getItem();
        }

        public int getItemCount() {
            return itemStack.getCount();
        }

        public int getUseDuration(LivingEntity livingEntity) {
            return itemStack.getUseDuration(livingEntity);
        }

        public int getSlotIndex() {
            return slotIndex;
        }

        @Override
        public String toString() {
            return "Entry[" + slotIndex + "] = " + itemStack;
        }

        public ItemStack copyItemStack() {
            return itemStack.copy();
        }
    }
}
