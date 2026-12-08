package com.blib.api.common.tag.v1;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageType;

import com.blib.mod.BLib;

public class BLibDamageTypeTags {

    /**
     * Damage types that skip armor but are still stopped by shields. Vanilla can't express this, since
     * {@code bypasses_shield} includes {@code bypasses_armor}; tag damage here instead.
     */
    public static final TagKey<DamageType> BYPASSES_ARMOR_ONLY = create("bypasses_armor_only");

    private BLibDamageTypeTags() {
        throw new UnsupportedOperationException();
    }

    private static TagKey<DamageType> create(String path) {
        return BLib.MOD.resources().createTagKey(Registries.DAMAGE_TYPE, path);
    }
}
