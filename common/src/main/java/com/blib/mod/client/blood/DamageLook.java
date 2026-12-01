package com.blib.mod.client.blood;

import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import com.blib.api.common.blood.v1.BloodType;
import com.blib.api.common.blood.v1.BloodTypeRegistry;

/**
 * Nov 30 - a hurt mob looks hurt. Flesh gets blood splatter; xenomorphs, insects, spiders and anything with a shell get
 * cracks with their blood showing through (the blood type's {@code damage_look}). It follows the mob's health in four
 * steps and clears again as it heals:
 *
 * <pre>
 * health lost   20%   40%   60%   80%+
 * blood         15%   30%   45%   60% of the body
 * cracks        a quarter, half, three quarters, then all of the crack pattern
 * </pre>
 *
 * It costs the server nothing and sends nothing: every player already knows each mob's health. Drawing a mob at full
 * health, or with advanced blood off, is a handful of field reads. Only from 20% health lost does a mob get one extra
 * pass over its model, and that pass skips every part of the model the overlay doesn't touch.
 */
public final class DamageLook {

    private DamageLook() {}

    /** What to draw over a mob this frame. */
    public record Pass(
        RenderType renderType,
        int packedLight,
        DamageLookTextures.Stage stage
    ) {}

    /** The stage, 0 to 4, for a mob's health. 0 = nothing to draw. */
    public static int stageFor(LivingEntity entity) {
        var max = entity.getMaxHealth();

        if (max <= 0.0F) {
            return 0;
        }

        var lost = 1.0F - entity.getHealth() / max;
        return lost < 0.2F ? 0 : Math.min(4, (int) (lost * 5.0F + 1.0E-4F));
    }

    /**
     * The overlay pass for this entity drawn with this texture, or null for none: advanced blood is off, the player
     * turned the look off, the mob is barely hurt, invisible or doesn't bleed, it isn't a mob in the world (the
     * spinning mob inside a spawner, a preview on a screen), or its overlay isn't made yet.
     */
    public static @Nullable Pass passFor(Entity entity, @Nullable ResourceLocation texture, int packedLight) {
        if (
            texture == null || !BloodClient.isEnabled() || !BloodConfig.damageLook
                || !(entity instanceof LivingEntity living) || entity.isInvisible()
        ) {
            return null;
        }

        var stage = stageFor(living);

        if (stage == 0) {
            return null;
        }

        // Only mobs that are really in the world: a spawner's spinning mob or a mob drawn on a screen is a copy the
        // level doesn't hold, and could have been saved with any health. Checked only for a hurt mob, so it's rare.
        if (entity.level().getEntity(entity.getId()) != entity) {
            return null;
        }

        var blood = BloodTypeRegistry.CLIENT.of(entity);

        if (!blood.bleeds() || blood.damageLook() == BloodType.DamageLook.NONE) {
            return null;
        }

        var overlay = DamageLookTextures.get(texture, blood, stage);

        if (overlay == null) {
            return null;
        }

        return blood.glow()
            ? new Pass(RenderType.entityTranslucentEmissive(overlay.texture()), LightTexture.FULL_BRIGHT, overlay)
            : new Pass(RenderType.entityTranslucent(overlay.texture()), packedLight, overlay);
    }
}
