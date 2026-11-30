package com.blib.api.common.blood.v1;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Nov 26 - which blood each mob bleeds. Two copies: {@link #SERVER}, filled by the data-pack loader, and
 * {@link #CLIENT}, filled from the server's sync packet. In a single-player world both live in the same game and must
 * never share state, which is why they are separate objects.
 */
public final class BloodTypeRegistry {

    public static final BloodTypeRegistry SERVER = new BloodTypeRegistry();

    public static final BloodTypeRegistry CLIENT = new BloodTypeRegistry();

    private volatile Map<ResourceLocation, BloodType> byId = Map.of();

    private volatile Map<ResourceLocation, BloodType> byEntityId = Map.of();

    /** Tag entries, highest priority first. */
    private volatile List<Map.Entry<TagKey<EntityType<?>>, BloodType>> byTag = List.of();

    private final Map<EntityType<?>, BloodType> resolved = new IdentityHashMap<>();

    /** Bumped on every replace, so whoever caches what was sent can tell it changed. */
    private volatile int version;

    private BloodTypeRegistry() {}

    public synchronized void replace(Collection<BloodType> types) {
        var ids = new HashMap<ResourceLocation, BloodType>();
        var entities = new HashMap<ResourceLocation, BloodType>();
        var tags = new ArrayList<Map.Entry<TagKey<EntityType<?>>, BloodType>>();
        var sorted = new ArrayList<>(types);
        // Lower priority first, so a higher one claiming the same id afterwards wins.
        sorted.sort(Comparator.comparingInt(BloodType::priority).thenComparing(type -> type.id().toString()));

        for (var type : sorted) {
            ids.put(type.id(), type);

            for (var entry : type.entities()) {
                var text = entry.trim();

                if (text.startsWith("#")) {
                    var tag = ResourceLocation.tryParse(text.substring(1));

                    if (tag != null) {
                        tags.add(Map.entry(TagKey.create(Registries.ENTITY_TYPE, tag), type));
                    }
                } else {
                    var id = ResourceLocation.tryParse(text);

                    if (id != null) {
                        entities.put(id, type);
                    }
                }
            }
        }

        // Highest priority first for the first-match tag walk.
        tags.sort(Comparator.comparingInt((Map.Entry<TagKey<EntityType<?>>, BloodType> e) -> e.getValue().priority()).reversed());
        this.byId = Map.copyOf(ids);
        this.byEntityId = Map.copyOf(entities);
        this.byTag = List.copyOf(tags);
        this.resolved.clear();
        this.version++;
    }

    /** Tags were reloaded or synced: the tag lookups have to be worked out again. */
    public synchronized void clearCache() {
        resolved.clear();
    }

    public int version() {
        return version;
    }

    public Collection<BloodType> all() {
        return byId.values();
    }

    public @Nullable BloodType byId(ResourceLocation id) {
        return byId.get(id);
    }

    public BloodType red() {
        return byId.getOrDefault(BloodType.RED_ID, BloodType.RED);
    }

    public BloodType of(Entity entity) {
        return of(entity.getType());
    }

    public synchronized BloodType of(EntityType<?> type) {
        var cached = resolved.get(type);

        if (cached != null) {
            return cached;
        }

        var found = byEntityId.get(EntityType.getKey(type));

        if (found == null) {
            for (var entry : byTag) {
                if (type.is(entry.getKey())) {
                    found = entry.getValue();
                    break;
                }
            }
        }

        if (found == null) {
            found = red();
        }

        resolved.put(type, found);
        return found;
    }
}
