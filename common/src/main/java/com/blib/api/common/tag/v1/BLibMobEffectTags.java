package com.blib.api.common.tag.v1;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffect;

import com.blib.mod.BLib;

public class BLibMobEffectTags {

    /**
     * Mob effects that drinking milk does not remove; they are reapplied with their original duration and amplifier.
     * Empty by default.
     */
    public static final TagKey<MobEffect> MILK_IMMUNE = create("milk_immune");

    /**
     * Mob effects that never show world particles, however they were applied. The inventory icon still shows. Empty by
     * default; mods add their own effects (e.g. cloaks).
     */
    public static final TagKey<MobEffect> NO_PARTICLES = create("no_particles");

    private BLibMobEffectTags() {
        throw new UnsupportedOperationException();
    }

    private static TagKey<MobEffect> create(String path) {
        return BLib.MOD.resources().createTagKey(Registries.MOB_EFFECT, path);
    }
}
