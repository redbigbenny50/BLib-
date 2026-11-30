package com.blib.mod.client.blood;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.RandomSource;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.blib.mod.BLib;

/**
 * Nov 26 - the stain sprite sheet, {@code assets/blib/textures/blood/stains.png} with its layout in
 * {@code stains.json}. The sheet is BLib's own pixel art, drawn for it in vanilla's style (one mid-tone, a highlight on
 * the upper-left edges, a shadow on the lower-right). Each texel's red is its shade, green the order a spreading stain
 * reaches it in (pools and runs grow by it), and alpha its coverage - the blood_stain shader reads all three. Reloaded
 * with the resource packs, so a pack can replace the art.
 */
public final class BloodSprites {

    public static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(BLib.MOD_ID, "textures/blood/stains.png");

    private static final ResourceLocation LAYOUT = ResourceLocation.fromNamespaceAndPath(BLib.MOD_ID, "textures/blood/stains.json");

    /**
     * One sprite. Positions in texels of the sheet; {@code size} the blob's own size in texels (16 to a block),
     * {@code length} a streak's length, {@code ax/ay} the point a run hangs from.
     */
    public record Sprite(
        int x,
        int y,
        int w,
        int h,
        float size,
        float length,
        float ax,
        float ay,
        float u0,
        float v0,
        float u1,
        float v1
    ) {}

    private static Object loadedFor;

    private static Map<String, List<Sprite>> sprites = Map.of();

    /** Texels a spreading sprite reaches at level 1 - the shader's Spread uniform. */
    private static float spread = 16.0F;

    private BloodSprites() {}

    public static float spread() {
        ensureLoaded();
        return spread;
    }

    public static @Nullable Sprite random(String kind, RandomSource random) {
        ensureLoaded();
        var list = sprites.get(kind);
        return list == null || list.isEmpty() ? null : list.get(random.nextInt(list.size()));
    }

    /** A sprite of this kind near the wanted size in texels, picked at random among the closest few. */
    public static @Nullable Sprite nearest(String kind, float size, RandomSource random) {
        ensureLoaded();
        var list = sprites.get(kind);

        if (list == null || list.isEmpty()) {
            return null;
        }

        var best = Float.MAX_VALUE;

        for (var sprite : list) {
            best = Math.min(best, Math.abs(sprite.size() - size));
        }

        var close = new ArrayList<Sprite>();

        for (var sprite : list) {
            if (Math.abs(sprite.size() - size) <= best + 1.0F) {
                close.add(sprite);
            }
        }

        return close.get(random.nextInt(close.size()));
    }

    private static void ensureLoaded() {
        var manager = Minecraft.getInstance().getResourceManager();

        if (loadedFor == manager) {
            return;
        }

        loadedFor = manager;
        var out = new HashMap<String, List<Sprite>>();

        try (var reader = manager.openAsReader(LAYOUT)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
            var width = GsonHelper.getAsInt(json, "width");
            var height = GsonHelper.getAsInt(json, "height");
            spread = GsonHelper.getAsFloat(json, "spread", 16.0F);
            var kinds = GsonHelper.getAsJsonObject(json, "sprites");

            for (var entry : kinds.entrySet()) {
                var list = new ArrayList<Sprite>();

                for (var element : entry.getValue().getAsJsonArray()) {
                    var s = element.getAsJsonObject();
                    var x = GsonHelper.getAsInt(s, "x");
                    var y = GsonHelper.getAsInt(s, "y");
                    var w = GsonHelper.getAsInt(s, "w");
                    var h = GsonHelper.getAsInt(s, "h");
                    list.add(
                        new Sprite(
                            x,
                            y,
                            w,
                            h,
                            GsonHelper.getAsFloat(s, "size", Math.max(w, h)),
                            GsonHelper.getAsFloat(s, "length", 0.0F),
                            GsonHelper.getAsFloat(s, "ax", w / 2.0F),
                            GsonHelper.getAsFloat(s, "ay", h / 2.0F),
                            x / (float) width,
                            y / (float) height,
                            (x + w) / (float) width,
                            (y + h) / (float) height
                        )
                    );
                }

                out.put(entry.getKey(), List.copyOf(list));
            }
        } catch (Exception e) {
            BLib.LOGGER.warn("[BLib] Couldn't read the blood stain layout: {}", e.getMessage());
        }

        sprites = Map.copyOf(out);
    }
}
