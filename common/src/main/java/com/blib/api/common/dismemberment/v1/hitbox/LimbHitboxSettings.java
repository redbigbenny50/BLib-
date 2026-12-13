package com.blib.api.common.dismemberment.v1.hitbox;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.Optional;

/**
 * Per-limb data-file overrides from {@code data/<namespace>/blib_hitboxes/<model>.json}; omitted fields keep the value
 * set in code. Fields: damage_multiplier, limb_damage_multiplier, sever_damage (0 = never severed), padding (blocks;
 * negative shrinks each cube, and a cube shrunk to nothing is left out), tags ({@code solid} and {@code platform} are
 * used by {@link LimbHitboxColliders}).
 */
public record LimbHitboxSettings(
    Optional<Float> damageMultiplier,
    Optional<Float> limbDamageMultiplier,
    Optional<Float> severDamage,
    Optional<Double> padding,
    Optional<List<String>> tags
) {

    public static final LimbHitboxSettings NONE = new LimbHitboxSettings(
        Optional.empty(),
        Optional.empty(),
        Optional.empty(),
        Optional.empty(),
        Optional.empty()
    );

    public static final Codec<LimbHitboxSettings> CODEC = RecordCodecBuilder.create(
        instance -> instance.group(
            Codec.FLOAT.optionalFieldOf("damage_multiplier").forGetter(LimbHitboxSettings::damageMultiplier),
            Codec.FLOAT.optionalFieldOf("limb_damage_multiplier").forGetter(LimbHitboxSettings::limbDamageMultiplier),
            Codec.FLOAT.optionalFieldOf("sever_damage").forGetter(LimbHitboxSettings::severDamage),
            Codec.DOUBLE.optionalFieldOf("padding").forGetter(LimbHitboxSettings::padding),
            Codec.STRING.listOf().optionalFieldOf("tags").forGetter(LimbHitboxSettings::tags)
        ).apply(instance, LimbHitboxSettings::new)
    );
}
