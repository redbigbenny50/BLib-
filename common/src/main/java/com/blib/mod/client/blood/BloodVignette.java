package com.blib.mod.client.blood;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import com.blib.api.common.blood.v1.BloodTypeRegistry;
import com.blib.mod.BLib;

/**
 * Nov 26 - a hurt player sees blood creep in from the edges of the screen: a flash with each wound that fades, and a
 * slow pulse while their health is low. Tinted with the player's own blood. After Cruor's (raiiiden, with permission);
 * the vignette texture is BLib's own.
 */
public final class BloodVignette {

    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(BLib.MOD_ID, "textures/gui/blood_vignette.png");

    /** The vignette texture's size in texels. */
    private static final int SIZE = 48;

    private static float flash;

    private static float previousFlash;

    private static int ticks;

    private BloodVignette() {}

    static void onHurt(float share) {
        flash = Math.min(1.0F, flash + share * 3.0F);
    }

    static void tick() {
        previousFlash = flash;
        flash *= 0.93F;
        ticks++;
    }

    static void clear() {
        flash = 0.0F;
        previousFlash = 0.0F;
    }

    public static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        if (!BloodClient.isEnabled() || !BloodConfig.vignette || BloodConfig.vignetteStrength <= 0.0F || BloodClient.deferToCruor()) {
            return;
        }

        var minecraft = Minecraft.getInstance();
        var player = minecraft.player;

        if (player == null || !player.isAlive() || player.isSpectator() || minecraft.options.hideGui) {
            return;
        }

        var type = BloodTypeRegistry.CLIENT.of(player);

        if (!type.bleeds()) {
            return;
        }

        var partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        var max = Math.max(player.getMaxHealth(), 1.0F);
        var low = Mth.clamp(1.0F - player.getHealth() / (max * 0.4F), 0.0F, 1.0F);
        var beat = 0.75F + 0.25F * Mth.sin((ticks + partialTick) * 0.35F);
        var alpha = Mth.clamp(Mth.lerp(partialTick, previousFlash, flash) * 0.85F + low * 0.55F * beat, 0.0F, 0.9F)
            * BloodConfig.vignetteStrength;

        if (alpha <= 0.01F) {
            return;
        }

        var rgb = type.color();
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(
            GlStateManager.SourceFactor.SRC_ALPHA,
            GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
            GlStateManager.SourceFactor.ZERO,
            GlStateManager.DestFactor.ONE
        );
        RenderSystem.depthMask(false);

        try {
            graphics.setColor((rgb >> 16 & 0xFF) / 255.0F, (rgb >> 8 & 0xFF) / 255.0F, (rgb & 0xFF) / 255.0F, Math.min(alpha, 1.0F));
            graphics.blit(TEXTURE, 0, 0, graphics.guiWidth(), graphics.guiHeight(), 0.0F, 0.0F, SIZE, SIZE, SIZE, SIZE);
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }
}
