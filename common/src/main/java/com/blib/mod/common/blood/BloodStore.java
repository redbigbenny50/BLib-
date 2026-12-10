package com.blib.mod.common.blood;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A dimension's blood, kept with the world: the last few minutes of {@link BloodRecord}s by chunk, and (in the
 * overworld's copy) the blood on weapons. A record is dropped once it is older than a stain lasts, so the store only
 * holds recent fighting, and an empty one costs nothing.
 * <p>
 * No world queries happen here except the rain check, which only runs while it rains and only looks at loaded chunks.
 * </p>
 */
public final class BloodStore extends SavedData {

    public static final String NAME = "blib_blood";

    /** A record is kept this long: as long as a stain lasts by default (10 minutes). */
    public static final long KEEP_TICKS = 12000L;

    /** Records one chunk keeps; the oldest go first. A mob farm's kill floor stays this small. */
    static final int MAX_PER_CHUNK = 96;

    /** Records a dimension keeps in all (about a megabyte of memory when full). */
    static final int MAX_TOTAL = 8000;

    /**
     * Rain checks one clean-up may make. Each asks the world whether a spot is under open, raining sky, which is not
     * free, so a full store is washed a slice of its chunks at a time instead of all at once.
     */
    private static final int RAIN_CHECKS = 400;

    private static final int RAIN_SLICES = 8;

    /** Rain washes open ground after about this long (the client's own wash takes the same). */
    private static final long RAIN_TICKS = 1400L;

    /**
     * No data fixer type (null). Both loaders handle a null type: NeoForge does, and Fabric API's SavedData hook does,
     * which this mod requires. A vanilla fixer type would be wrong for a mod's own file.
     */
    private static final SavedData.Factory<BloodStore> FACTORY = new SavedData.Factory<>(
        BloodStore::new,
        BloodStore::load,
        null
    );

    /** Which weapon of a holder: its item, and whether it is held in the off hand (a dual-wield dagger). */
    public record WeaponKey(
        ResourceLocation item,
        boolean offHand
    ) {}

    /** Blood on one holder's weapon. */
    public static final class WeaponBlood {

        public ResourceLocation type;

        public float coverage;

        public long born;

        WeaponBlood(ResourceLocation type) {
            this.type = type;
        }
    }

    /** A mob that is still bleeding, so its trail can be kept. Not saved. */
    static final class Wound {

        ResourceLocation type;

        int ticksLeft;

        double lastX;

        double lastZ;

        Wound(ResourceLocation type) {
            this.type = type;
        }
    }

    private final Long2ObjectOpenHashMap<ArrayList<BloodRecord>> byChunk = new Long2ObjectOpenHashMap<>();

    private final Map<UUID, Map<WeaponKey, WeaponBlood>> weapons = new HashMap<>();

    final Int2ObjectOpenHashMap<Wound> wounds = new Int2ObjectOpenHashMap<>();

    private int total;

    private long nextId = 1L;

    /** The latest game time seen, so records that have aged out are not written to disk. */
    private long latestTime;

    private int rainSlice;

    public static BloodStore of(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    /** {@return this dimension's store if it has ever held anything, else null} Never creates one. */
    public static @Nullable BloodStore peek(ServerLevel level) {
        return level.getDataStorage().get(FACTORY, NAME);
    }

    public boolean isEmpty() {
        return total == 0;
    }

    public long nextId() {
        setDirty();
        return nextId++;
    }

    /** Removes one kept trail drop (not a hit) from any chunk. Only reached when the store is full, so rarely. */
    private boolean evictOneDrop() {
        var iterator = byChunk.values().iterator();

        while (iterator.hasNext()) {
            var records = iterator.next();

            for (int i = 0; i < records.size(); i++) {
                if (records.get(i).kind() != BloodRecord.KIND_HIT) {
                    records.remove(i);
                    total--;

                    if (records.isEmpty()) {
                        iterator.remove();
                    }

                    return true;
                }
            }
        }

        return false;
    }

    public void add(BloodRecord record) {
        var key = ChunkPos.asLong(SectionPos.blockToSectionCoord(record.x()), SectionPos.blockToSectionCoord(record.z()));
        var list = byChunk.get(key);

        if (list == null) {
            list = new ArrayList<>(8);
            byChunk.put(key, list);
        }

        if (list.size() >= MAX_PER_CHUNK) {
            list.remove(0);
            total--;
        } else if (total >= MAX_TOTAL) {
            // Full: a trail drop is not kept, and a hit takes the place of a trail drop anywhere (or, failing that, of
            // this chunk's oldest record), so the trail drops give way first.
            if (record.kind() != BloodRecord.KIND_HIT || (!evictOneDrop() && list.isEmpty())) {
                if (list.isEmpty()) {
                    byChunk.remove(key);
                }

                return;
            }

            if (total >= MAX_TOTAL) {
                list.remove(0);
                total--;
            }
        }

        // Evicting a drop can empty and unlist this very chunk; list it again.
        if (byChunk.get(key) != list) {
            byChunk.put(key, list);
        }

        list.add(record);
        total++;
        latestTime = Math.max(latestTime, record.time());
        setDirty();
    }

    /** Every record in the chunks within {@code radius} chunks of (cx, cz) that the filter lets through. */
    void collect(int cx, int cz, int radius, long now, ChunkFilter filter, List<BloodRecord> out) {
        if (total == 0) {
            return;
        }

        // Look up the chunks in range directly when that is fewer than walking every stained chunk in the dimension.
        var side = 2L * radius + 1;

        if (side * side < byChunk.size()) {
            for (var x = cx - radius; x <= cx + radius; x++) {
                for (var z = cz - radius; z <= cz + radius; z++) {
                    var records = byChunk.get(ChunkPos.asLong(x, z));

                    if (records == null || !filter.test(x, z)) {
                        continue;
                    }

                    for (var record : records) {
                        if (now - record.time() < KEEP_TICKS) {
                            out.add(record);
                        }
                    }
                }
            }

            return;
        }

        var iterator = byChunk.long2ObjectEntrySet().fastIterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();
            var x = ChunkPos.getX(entry.getLongKey());
            var z = ChunkPos.getZ(entry.getLongKey());

            if (Math.abs(x - cx) > radius || Math.abs(z - cz) > radius || !filter.test(x, z)) {
                continue;
            }

            for (var record : entry.getValue()) {
                if (now - record.time() < KEEP_TICKS) {
                    out.add(record);
                }
            }
        }
    }

    @FunctionalInterface
    interface ChunkFilter {

        boolean test(int chunkX, int chunkZ);
    }

    /**
     * Drops what has aged out and, while it rains, what lay under open sky. Ageing out is a number compare per record.
     * The rain check costs more, so each pass only looks at one slice of the chunks and stops at {@link #RAIN_CHECKS}.
     */
    void prune(ServerLevel level) {
        if (total == 0) {
            return;
        }

        var now = level.getGameTime();
        latestTime = Math.max(latestTime, now);
        var raining = level.isRaining();
        var slice = rainSlice = (rainSlice + 1) % RAIN_SLICES;
        var pos = new BlockPos.MutableBlockPos();
        var checks = new int[1];
        var removed = 0;
        var iterator = byChunk.long2ObjectEntrySet().fastIterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();
            var list = entry.getValue();
            var before = list.size();
            var key = entry.getLongKey();
            var wash = raining
                && checks[0] < RAIN_CHECKS
                && Math.floorMod(ChunkPos.getX(key) + ChunkPos.getZ(key), RAIN_SLICES) == slice
                && level.hasChunk(ChunkPos.getX(key), ChunkPos.getZ(key));

            list.removeIf(record -> {
                var age = now - record.time();

                if (age >= KEEP_TICKS || age < 0) {
                    return true;
                }

                if (!wash || age <= RAIN_TICKS || checks[0] >= RAIN_CHECKS) {
                    return false;
                }

                checks[0]++;
                return level.isRainingAt(pos.set(record.vx(), record.vy() + 1.0, record.vz()));
            });

            removed += before - list.size();

            if (list.isEmpty()) {
                iterator.remove();
            }
        }

        if (removed > 0) {
            total -= removed;
            setDirty();
        }
    }

    void clear() {
        if (total > 0 || !weapons.isEmpty()) {
            setDirty();
        }

        byChunk.clear();
        weapons.clear();
        wounds.clear();
        total = 0;
    }

    // ------------------------------------------------------------------------------------------------ weapons

    public boolean hasWeapons() {
        return !weapons.isEmpty();
    }

    /**
     * The blood on this holder's weapons by item and hand, or null. Kept in the overworld's store for every dimension.
     */
    public @Nullable Map<WeaponKey, WeaponBlood> weapons(UUID holder) {
        return weapons.get(holder);
    }

    WeaponBlood weapon(UUID holder, ResourceLocation item, boolean offHand, ResourceLocation type) {
        var perItem = weapons.computeIfAbsent(holder, id -> new HashMap<>(2));
        var key = new WeaponKey(item, offHand);
        var blood = perItem.get(key);

        if (blood == null || !blood.type.equals(type)) {
            blood = new WeaponBlood(type);
            perItem.put(key, blood);
        }

        setDirty();
        return blood;
    }

    void forgetWeapons(UUID holder) {
        if (weapons.remove(holder) != null) {
            setDirty();
        }
    }

    /** Drops weapon blood older than {@code keepTicks}; returns the holders that still have some. */
    Iterable<UUID> pruneWeapons(long now, long keepTicks) {
        var iterator = weapons.entrySet().iterator();

        while (iterator.hasNext()) {
            var perItem = iterator.next().getValue();

            if (perItem.values().removeIf(blood -> now - blood.born >= keepTicks || now < blood.born)) {
                setDirty();
            }

            if (perItem.isEmpty()) {
                iterator.remove();
            }
        }

        return new ArrayList<>(weapons.keySet());
    }

    // ------------------------------------------------------------------------------------------------ saving

    /**
     * Records are written as one packed block of bytes with a short list of the blood type ids they use, not as a tag
     * per record: a full store is thousands of records, and thousands of little tags would be slow to build and to
     * write every time the world saves.
     */
    private static BloodStore load(CompoundTag tag, HolderLookup.Provider registries) {
        var store = new BloodStore();
        store.nextId = Math.max(1L, tag.getLong("next_id"));
        var types = new ArrayList<ResourceLocation>();

        for (var element : tag.getList("types", Tag.TAG_STRING)) {
            types.add(ResourceLocation.tryParse(element.getAsString()));
        }

        try (var in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(tag.getByteArray("records")))) {
            var count = tag.getInt("count");

            for (var i = 0; i < count; i++) {
                var id = in.readLong();
                var time = in.readLong();
                var typeIndex = in.readUnsignedShort();
                var x = in.readDouble();
                var y = in.readDouble();
                var z = in.readDouble();
                var vx = in.readDouble();
                var vy = in.readDouble();
                var vz = in.readDouble();
                var dx = in.readFloat();
                var dy = in.readFloat();
                var dz = in.readFloat();
                var damage = in.readFloat();
                var packed = in.readInt();
                var seed = in.readInt();
                var width = in.readFloat();
                var type = typeIndex < types.size() ? types.get(typeIndex) : null;

                if (type != null) {
                    store.add(new BloodRecord(id, time, type, x, y, z, vx, vy, vz, dx, dy, dz, damage, packed, seed, width));
                }
            }
        } catch (java.io.IOException e) {
            // A cut-short block: keep what was read.
        }

        for (var element : tag.getList("weapons", Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) element;
            var item = ResourceLocation.tryParse(entry.getString("item"));
            var type = ResourceLocation.tryParse(entry.getString("type"));

            if (item == null || type == null || !entry.hasUUID("holder")) {
                continue;
            }

            // Absent on older saves: main hand.
            var blood = store.weapon(entry.getUUID("holder"), item, entry.getBoolean("offHand"), type);
            blood.coverage = entry.getFloat("coverage");
            blood.born = entry.getLong("born");
        }

        store.setDirty(false);
        return store;
    }

    @Override
    public @NotNull CompoundTag save(@NotNull CompoundTag tag, HolderLookup.@NotNull Provider registries) {
        tag.putLong("next_id", nextId);
        var types = new ArrayList<ResourceLocation>();
        var typeList = new ListTag();
        var bytes = new java.io.ByteArrayOutputStream(Math.max(64, total * 96));
        var count = 0;

        try (var out = new java.io.DataOutputStream(bytes)) {
            for (var list : byChunk.values()) {
                for (var record : list) {
                    // Aged out since the last clean-up: not worth writing.
                    if (latestTime - record.time() >= KEEP_TICKS) {
                        continue;
                    }

                    var typeIndex = types.indexOf(record.type());

                    if (typeIndex < 0) {
                        typeIndex = types.size();
                        types.add(record.type());
                        typeList.add(net.minecraft.nbt.StringTag.valueOf(record.type().toString()));
                    }

                    out.writeLong(record.id());
                    out.writeLong(record.time());
                    out.writeShort(typeIndex);
                    out.writeDouble(record.x());
                    out.writeDouble(record.y());
                    out.writeDouble(record.z());
                    out.writeDouble(record.vx());
                    out.writeDouble(record.vy());
                    out.writeDouble(record.vz());
                    out.writeFloat(record.dirX());
                    out.writeFloat(record.dirY());
                    out.writeFloat(record.dirZ());
                    out.writeFloat(record.damage());
                    out.writeInt(record.packed());
                    out.writeInt(record.seed());
                    out.writeFloat(record.width());
                    count++;
                }
            }
        } catch (java.io.IOException e) {
            count = 0;
        }

        tag.put("types", typeList);
        tag.putInt("count", count);
        tag.putByteArray("records", count == 0 ? new byte[0] : bytes.toByteArray());
        var weaponList = new ListTag();

        for (var holder : weapons.entrySet()) {
            for (var item : holder.getValue().entrySet()) {
                var entry = new CompoundTag();
                entry.putUUID("holder", holder.getKey());
                entry.putString("item", item.getKey().item().toString());
                entry.putBoolean("offHand", item.getKey().offHand());
                entry.putString("type", item.getValue().type.toString());
                entry.putFloat("coverage", item.getValue().coverage);
                entry.putLong("born", item.getValue().born);
                weaponList.add(entry);
            }
        }

        tag.put("weapons", weaponList);
        return tag;
    }
}
