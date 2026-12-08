package com.blib.api.common.dismemberment.v1;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Server-only map from limb id to its spawn-position function, kept apart because functions can't be serialized. Limbs
 * without one use {@link #DEFAULT_PROVIDER} (the entity's vertical centre).
 */
public final class SpawnFunctionRegistry {

    /** Default spawn position when no custom function is registered: entity's vertical center. */
    public static final Function<LivingEntity, Vec3> DEFAULT_PROVIDER =
        entity -> new Vec3(0.0, entity.getBbHeight() * 0.5, 0.0);

    private static final Map<ResourceLocation, Function<LivingEntity, Vec3>> PROVIDERS = new ConcurrentHashMap<>();

    private SpawnFunctionRegistry() {}

    public static void register(ResourceLocation limbId, Function<LivingEntity, Vec3> provider) {
        Objects.requireNonNull(limbId, "limbId");
        Objects.requireNonNull(provider, "provider");
        PROVIDERS.put(limbId, provider);
    }

    /** Returns the registered provider for {@code limbId}, falling back to {@link #DEFAULT_PROVIDER}. */
    public static Function<LivingEntity, Vec3> get(ResourceLocation limbId) {
        return PROVIDERS.getOrDefault(limbId, DEFAULT_PROVIDER);
    }
}
