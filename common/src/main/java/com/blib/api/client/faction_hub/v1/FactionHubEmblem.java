package com.blib.api.client.faction_hub.v1;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * Nov 29 - what is drawn on a faction card, centred on {@code (cx, cy)} in hub units.
 */
@FunctionalInterface
public interface FactionHubEmblem {

    void draw(FactionHubScreen.Painter painter, GuiGraphics graphics, FactionHubPalette palette, int cx, int cy);

    /** A 48x48 picture already in the page's colours, drawn one texel to one hub unit (sigils). */
    static FactionHubEmblem sprite(ResourceLocation texture) {
        return (painter, graphics, palette, cx, cy) -> {
            RenderSystem.enableBlend();
            graphics.blit(texture, cx - 24, cy - 24, 0, 0, 48, 48, 48, 48);
        };
    }

    /**
     * A white mask tinted with the page's highlight, at four texels to a hub unit, so it is shrunk only to its real
     * size at GUI scale 4 and never resized by code. [stated] the faction logos must fit "without changing them to
     * size with code". The mask is the art fitted to 216x184 texels (a 54x46 slot).
     */
    static FactionHubEmblem hires(ResourceLocation texture, int width, int height) {
        return (painter, graphics, palette, cx, cy) -> {
            var pose = graphics.pose();
            pose.pushPose();
            pose.translate(cx - width / 8.0F, cy - height / 8.0F, 0.0F);
            pose.scale(0.25F, 0.25F, 1.0F);
            RenderSystem.enableBlend();
            graphics.setColor(
                (palette.hi() >> 16 & 0xFF) / 255.0F,
                (palette.hi() >> 8 & 0xFF) / 255.0F,
                (palette.hi() & 0xFF) / 255.0F,
                1.0F
            );
            graphics.blit(texture, 0, 0, 0, 0, width, height, width, height);
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            pose.popPose();
        };
    }

    /** The dotted "EMBLEM" frame used where a faction's emblem has not been made yet. */
    static FactionHubEmblem placeholder() {
        return (painter, graphics, palette, cx, cy) -> painter.emblemSlot(palette, cx, cy, "EMBLEM");
    }
}
