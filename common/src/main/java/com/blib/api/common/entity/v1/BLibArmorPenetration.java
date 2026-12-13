package com.blib.api.common.entity.v1;

import net.minecraft.world.damagesource.DamageSource;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.ToDoubleFunction;

/**
 * Armour penetration shared between mods. A mod registers how much armour and toughness a hit leaves standing
 * (avp_human's Armor Penetration gene), and every armour calculation asks here: vanilla's through avp_human's mixin,
 * and mobs that work out their own armour (the yautja) directly, since an override never reaches a mixin on
 * LivingEntity's method.
 */
public final class BLibArmorPenetration {

    private static final List<ToDoubleFunction<DamageSource>> KEPT = new CopyOnWriteArrayList<>();

    private BLibArmorPenetration() {}

    /** Adds a source of penetration: it returns the fraction of armour and toughness kept, 1 for none pierced. */
    public static void register(ToDoubleFunction<DamageSource> armorKept) {
        KEPT.add(armorKept);
    }

    /** {@return the fraction of armour and toughness this hit leaves standing}, 0..1, 1 when nothing is registered. */
    public static float armorKept(DamageSource source) {
        var kept = 1.0D;

        for (var function : KEPT) {
            kept *= Math.max(0.0D, Math.min(1.0D, function.applyAsDouble(source)));
        }

        return (float) kept;
    }
}
