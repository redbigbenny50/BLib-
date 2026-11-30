package com.blib.mod.common.registry.init;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;

import com.blib.api.common.registry.v1.BLibHolder;
import com.blib.api.common.registry.v1.BLibRegistry;
import com.blib.mod.BLib;

/**
 * Nov 26 - advanced blood's sounds: BLib's own, synthesised for it (wet splats, drips and squelching steps).
 */
public class BLibSoundEvents {

    private static final BLibRegistry<SoundEvent> REGISTRY = BLib.MOD.registries().create(BuiltInRegistries.SOUND_EVENT);

    /** A drop of blood landing. */
    public static final BLibHolder<SoundEvent> BLOOD_SPLAT = create("blood.splat");

    /** Blood dripping from a ceiling or a weapon. */
    public static final BLibHolder<SoundEvent> BLOOD_DRIP = create("blood.drip");

    /** Stepping in a pool of blood. */
    public static final BLibHolder<SoundEvent> BLOOD_STEP = create("blood.step");

    private static BLibHolder<SoundEvent> create(String path) {
        var id = ResourceLocation.fromNamespaceAndPath(BLib.MOD_ID, path);
        return REGISTRY.createHolder(path, () -> SoundEvent.createVariableRangeEvent(id));
    }

    public static void initialize() {
        REGISTRY.registerAll();
    }
}
