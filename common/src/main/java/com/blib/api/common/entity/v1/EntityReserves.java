package com.blib.api.common.entity.v1;

import com.just.codec.Codec;
import com.just.codec.impl.Codecs;
import net.minecraft.world.entity.EntityType;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

public class EntityReserves {

    /**
     * Saved as mob-type name to count. A name that is no mob right now (its mod was removed) is kept aside and saved
     * back unchanged, so one missing mob type never fails the whole table and putting the mod back brings the count
     * back.
     */
    public static final Codec<EntityReserves> CODEC = Codec.unboundedMap(
        Codecs.STRING,
        Codecs.INT
    )
        .xmap(
            map -> {
                var reserves = new EntityReserves();
                map.forEach((name, count) -> {
                    var id = net.minecraft.resources.ResourceLocation.tryParse(name);
                    var type = id == null
                        ? null
                        : net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);

                    if (type != null) {
                        reserves.add(type, count);
                    } else if (count != null && count > 0) {
                        reserves.unreadByName.put(name, count);
                    }
                });
                return reserves;
            },
            reserves -> {
                var out = new HashMap<String, Integer>();
                reserves.unreadByName.forEach(out::put);
                reserves.getBackingMap().forEach((type, count) -> out.put(EntityType.getKey(type).toString(), count));
                return out;
            }
        );

    private final Map<EntityType<?>, Integer> entityTypesToCountMap;

    /** Counts saved under mob types that do not exist right now (see {@link #CODEC}); never counted or spawned. */
    private final Map<String, Integer> unreadByName = new HashMap<>();

    public EntityReserves() {
        this.entityTypesToCountMap = new HashMap<>();
    }

    public void add(EntityType<?> entityType, int count) {
        entityTypesToCountMap.compute(entityType, ($1, currentCount) -> {
            if (currentCount == null) {
                return Math.max(count, 0);
            }

            return Math.max(count + currentCount, 0);
        });
    }

    public void putAll(Map<EntityType<?>, Integer> map) {
        entityTypesToCountMap.putAll(map);
    }

    public int getCount(EntityType<?> entityType) {
        return entityTypesToCountMap.getOrDefault(entityType, 0);
    }

    public int getCount() {
        return getCountMatching(BLibEntityPredicates.alwaysTrue());
    }

    public int getCountMatching(Predicate<EntityType<?>> predicate) {
        return entityTypesToCountMap.entrySet()
            .stream()
            .filter(entry -> predicate.test(entry.getKey()))
            .mapToInt(Map.Entry::getValue)
            .sum();
    }

    public List<EntityType<?>> getAvailableEntityTypes() {
        return entityTypesToCountMap.keySet()
            .stream()
            .filter(key -> entityTypesToCountMap.getOrDefault(key, 0) > 0)
            .toList();
    }

    public Map<EntityType<?>, Integer> getBackingMap() {
        return Collections.unmodifiableMap(entityTypesToCountMap);
    }
}
