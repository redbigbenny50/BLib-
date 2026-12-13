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
 * The stain sprite sheet, {@code assets/blib/textures/blood/stains.png} with its layout in {@code stains.json}. The
 * sheet is BLib's own pixel art, drawn for it in vanilla's style (one mid-tone, a highlight on the upper-left edges, a
 * shadow on the lower-right). Each texel's red is its shade, green the order a spreading stain reaches it in (pools and
 * runs grow by it), and alpha its coverage - the blood_stain shader reads all three. Reloaded with the resource packs,
 * so a pack can replace the art.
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

    /**
     * The sheet again, for the game's ordinary cutout material (which a shader pack lights and shadows): plain grey
     * shade with solid-or-nothing coverage. That material cannot grow a pool texel by texel the way BLib's own shader
     * does, so the sheet is laid out {@link #FRAMES} times, each frame showing a little more: a spreading sprite (a
     * run, a pool) fills out in the order it spreads, and every sprite breaks up into specks as it is thinned. Made
     * from the stain sheet when first needed and again whenever the resource packs change.
     */
    private static final ResourceLocation PLAIN = ResourceLocation.fromNamespaceAndPath(BLib.MOD_ID, "dynamic/blood_stains_plain");

    static final int FRAMES = 16;

    static final int FRAME_COLUMNS = 4;

    static final int FRAME_ROWS = 4;

    /**
     * How much of a spreading sprite's showing order is its spread; the rest is the speckle it breaks up by. Nearly all
     * of it, so a growing pool keeps a clean edge instead of a scatter of stray texels.
     */
    static final float SPREAD_SHARE = 0.95F;

    private static Object plainFor;

    private static boolean plainReady;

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

    /** The frame that shows everything up to {@code showing} (0..1) of a sprite, or -1 for nothing at all. */
    static int frame(float showing) {
        if (showing <= 0.0F) {
            return -1;
        }

        return Math.min(FRAMES - 1, (int) Math.ceil(showing * FRAMES) - 1);
    }

    /**
     * Called after every client resource reload. The resource manager object itself never changes, so the caches cannot
     * key on it alone: this makes the layout and the plain sheet load again, and drops the weapon blood masks cut from
     * the old item art.
     */
    public static void reloaded() {
        loadedFor = null;
        plainFor = null;
        WeaponBlood.releaseMasks();
    }

    /** {@return the plain sheet, or null if it could not be made} Render thread only. */
    public static @Nullable ResourceLocation plainTexture() {
        var manager = Minecraft.getInstance().getResourceManager();

        if (plainFor != manager) {
            plainFor = manager;
            plainReady = buildPlain(manager);
        }

        return plainReady ? PLAIN : null;
    }

    private static boolean buildPlain(net.minecraft.server.packs.resources.ResourceManager manager) {
        ensureLoaded();

        try (var stream = manager.open(TEXTURE); var source = com.mojang.blaze3d.platform.NativeImage.read(stream)) {
            var width = source.getWidth();
            var height = source.getHeight();
            var spreading = new boolean[width * height];

            for (var kind : new String[] { "run", "pool" }) {
                for (var sprite : sprites.getOrDefault(kind, List.of())) {
                    for (var y = Math.max(0, sprite.y()); y < Math.min(height, sprite.y() + sprite.h()); y++) {
                        for (var x = Math.max(0, sprite.x()); x < Math.min(width, sprite.x() + sprite.w()); x++) {
                            spreading[x + y * width] = true;
                        }
                    }
                }
            }

            var image = new com.mojang.blaze3d.platform.NativeImage(width * FRAME_COLUMNS, height * FRAME_ROWS, true);

            try {
                for (var y = 0; y < height; y++) {
                    for (var x = 0; x < width; x++) {
                        // Packed alpha, blue, green, red.
                        var pixel = source.getPixelRGBA(x, y);

                        if ((pixel >>> 24) < 16) {
                            continue;
                        }

                        var shade = pixel & 0xFF;
                        var reach = (pixel >> 8 & 0xFF) / 255.0F;
                        var speck = speck(x, y);
                        var order = spreading[x + y * width] ? SPREAD_SHARE * reach + (1.0F - SPREAD_SHARE) * speck : speck;
                        var solid = 0xFF000000 | shade << 16 | shade << 8 | shade;

                        for (var frame = 0; frame < FRAMES; frame++) {
                            if (order <= (frame + 1) / (float) FRAMES) {
                                image.setPixelRGBA((frame % FRAME_COLUMNS) * width + x, (frame / FRAME_COLUMNS) * height + y, solid);
                            }
                        }
                    }
                }

                Minecraft.getInstance()
                    .getTextureManager()
                    .register(PLAIN, new net.minecraft.client.renderer.texture.DynamicTexture(image));
            } catch (RuntimeException e) {
                // Not handed to the texture manager, so nothing else will ever free it.
                image.close();
                throw e;
            }

            return true;
        } catch (Exception e) {
            BLib.LOGGER.warn("[BLib] Couldn't make the plain blood stain sheet: {}", e.getMessage());
            return false;
        }
    }

    /** A fixed scatter value in 0..1 for a texel. */
    private static float speck(int x, int y) {
        var h = x * 374761393 + y * 668265263;
        h = (h ^ h >>> 13) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFF) / 65535.0F;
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
