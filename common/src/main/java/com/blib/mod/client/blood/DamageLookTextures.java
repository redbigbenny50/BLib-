package com.blib.mod.client.blood;

import com.mojang.blaze3d.platform.NativeImage;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import com.blib.api.client.texture.v1.AzGlowCoverage;
import com.blib.api.common.blood.v1.BloodType;
import com.blib.mod.BLib;

/**
 * Nov 30 - the textures a hurt mob is drawn over with (see {@link DamageLook}). Render thread only, apart from the
 * pattern work handed to a background thread.
 * <p>
 * For each mob texture a <b>pattern</b> is worked out once, off the render thread: the order the texture's pixels get
 * covered in. Blood grows out from a few dozen fixed wound spots; cracks come from one 16x16 tile repeated over the
 * skin and grown like the block-breaking cracks. A stage texture is then cut from the pattern the first time a mob of
 * that texture and blood colour reaches that stage.
 * <p>
 * Cost: nothing at all on the server and nothing on the network, since health is already sent to every player. On the
 * client, a stage texture is made at the mob texture's pixel-art resolution (a 512 drone sheet with 2-pixel texels
 * gives a 256 overlay), and one nobody has drawn for {@value #IDLE_MILLIS} ms is freed again.
 */
public final class DamageLookTextures {

    /** Body coverage for blood at each stage: 20, 40, 60 and 80%+ health lost. */
    private static final float[] BLOOD_COVER = { 0.15F, 0.30F, 0.45F, 0.60F };

    /** Share of the crack network shown at each stage; the whole network covers about a third of the body. */
    private static final float[] CRACK_SHOW = { 0.25F, 0.50F, 0.75F, 1.0F };

    private static final int IDLE_MILLIS = 30_000;

    private static final int SWEEP_MILLIS = 10_000;

    private static final int TILE = 16;

    /** Tones along a crack, multiplying the blood colour: the line itself, a lit lip, a bright highlight. */
    private static final float LIP = 1.0F;

    private static final float SHINE = 1.3F;

    private static final Map<ResourceLocation, Pattern> PATTERNS = new HashMap<>();

    private static final CrackTile CRACK_TILE = CrackTile.grow(4);

    private static long nextSweep;

    private static int nextId;

    /** At most this many stage textures are made per 50 ms, so a big fight never makes the game stutter. */
    private static final int MAKES_PER_TICK = 2;

    private static long makeTick;

    private static int makesLeft;

    private DamageLookTextures() {}

    /** A stage texture ready to draw, with the parts of the skin it actually covers. */
    public record Stage(
        ResourceLocation texture,
        AzGlowCoverage coverage
    ) {}

    /**
     * The overlay for this mob texture, blood type and stage (1 to 4), or null while it is still being made or when the
     * texture can't be read (a downloaded player skin, say).
     */
    public static @Nullable Stage get(ResourceLocation base, BloodType blood, int stage) {
        var now = Util.getMillis();

        if (now >= nextSweep) {
            nextSweep = now + SWEEP_MILLIS;
            sweep(now);
        }

        var pattern = PATTERNS.get(base);

        if (pattern == null) {
            pattern = new Pattern(base);
            PATTERNS.put(base, pattern);
            pattern.start();
            return null;
        }

        if (pattern.state == Pattern.RETRY && now >= pattern.retryAt) {
            pattern.start();
            return null;
        }

        return pattern.stage(blood, stage, now);
    }

    /** Frees every overlay: advanced blood was turned off, or the world was left. */
    public static void clear() {
        for (var pattern : PATTERNS.values()) {
            pattern.release();
        }

        PATTERNS.clear();
    }

    private static void sweep(long now) {
        // A resource pack was switched: mob textures may have changed, so every pattern is worked out again.
        var packs = String.join(",", Minecraft.getInstance().getResourcePackRepository().getSelectedIds());

        if (!packs.equals(lastPacks)) {
            var first = lastPacks == null;
            lastPacks = packs;

            if (!first) {
                clear();
                return;
            }
        }

        for (var pattern : PATTERNS.values()) {
            pattern.releaseIdle(now);
        }
    }

    private static @Nullable String lastPacks;

    private static ResourceLocation nextLocation() {
        return ResourceLocation.fromNamespaceAndPath("blib", "damage_look/" + nextId++);
    }

    /** Covering order of one mob texture, at its pixel-art resolution. */
    private static final class Pattern {

        private final ResourceLocation base;

        static final int READING = 0;

        static final int READY = 1;

        /** Not a texture file (a downloaded player skin): never tried again. */
        static final int UNREADABLE = 2;

        /** Reading failed for some other reason (mid resource reload, say): tried again after a while. */
        static final int RETRY = 3;

        volatile int state;

        long retryAt;

        private int width;

        private int height;

        /** Pixels per texel of the mob's art. */
        private int cell;

        private boolean[] solid;

        /** Blood: when each texel is covered, 0 to 1; above 1 = never. */
        private float[] bloodOrder;

        /** Keyed by look, glow and colour; four stages each, made as they are needed. */
        private final Int2ObjectOpenHashMap<Made[]> made = new Int2ObjectOpenHashMap<>();

        Pattern(ResourceLocation base) {
            this.base = base;
        }

        void start() {
            state = READING;
            Util.backgroundExecutor().execute(() -> {
                try {
                    state = build() ? READY : UNREADABLE;
                } catch (Exception e) {
                    retryAt = Util.getMillis() + SWEEP_MILLIS;
                    state = RETRY;
                    BLib.LOGGER.debug("[BLib] Damage look for {} will be tried again: {}", base, e.toString());
                }
            });
        }

        /** False when the texture isn't a resource at all. */
        private boolean build() throws Exception {
            var resource = Minecraft.getInstance().getResourceManager().getResource(base);

            if (resource.isEmpty()) {
                return false;
            }

            try (var stream = resource.get().open(); var image = NativeImage.read(stream)) {
                var w = image.getWidth();
                var h = image.getHeight();
                // An animated texture is drawn one frame at a time and its UVs cover one frame, so the overlay is one
                // frame big. A pixel counts as skin if it is skin in any frame.
                var frameW = w;
                var frameH = h;
                var animation = resource.get().metadata().getSection(AnimationMetadataSection.SERIALIZER);

                if (animation.isPresent()) {
                    var size = animation.get().calculateFrameSize(w, h);
                    frameW = Math.max(1, Math.min(w, size.width()));
                    frameH = Math.max(1, Math.min(h, size.height()));
                }

                // Pixels per texel of the art: about 256 texels across, and always a whole share of the frame so the
                // overlay's pixels sit exactly on the mob's.
                cell = Math.max(1, Integer.highestOneBit(Math.max(1, Math.max(frameW, frameH) / 256)));

                while (cell > 1 && (frameW % cell != 0 || frameH % cell != 0)) {
                    cell >>= 1;
                }

                width = frameW / cell;
                height = frameH / cell;
                var skin = new boolean[width * height];

                for (int fy = 0; fy + frameH <= h; fy += frameH) {
                    for (int fx = 0; fx + frameW <= w; fx += frameW) {
                        for (int y = 0; y < height; y++) {
                            for (int x = 0; x < width; x++) {
                                var at = y * width + x;

                                if (!skin[at]) {
                                    var px = fx + x * cell + cell / 2;
                                    var py = fy + y * cell + cell / 2;
                                    skin[at] = (image.getPixelRGBA(px, py) >>> 24) > 20;
                                }
                            }
                        }
                    }
                }

                solid = skin;
            }

            bloodOrder = growBlood();
            return true;
        }

        /** Splats grow out from fixed wound spots; ragged edges come from a little noise. */
        private float[] growBlood() {
            var random = new Random(base.hashCode());
            var cells = new ArrayList<Integer>();

            for (int i = 0; i < solid.length; i++) {
                if (solid[i]) {
                    cells.add(i);
                }
            }

            var order = new float[solid.length];
            Arrays.fill(order, 2.0F);

            if (cells.isEmpty()) {
                return order;
            }

            var spots = Math.max(8, Math.min(400, cells.size() / 90));
            var sx = new int[spots];
            var sy = new int[spots];
            var reach = new float[spots];

            for (int s = 0; s < spots; s++) {
                var at = cells.get(random.nextInt(cells.size()));
                sx[s] = at % width;
                sy[s] = at / width;
                reach[s] = 0.6F + random.nextFloat();
            }

            var keys = new float[cells.size()];

            for (int i = 0; i < keys.length; i++) {
                var at = cells.get(i);
                var x = at % width;
                var y = at / width;
                var best = Float.MAX_VALUE;

                for (int s = 0; s < spots; s++) {
                    var dx = x - sx[s];
                    var dy = y - sy[s];
                    var d = (float) Math.sqrt(dx * dx + dy * dy) * reach[s];

                    if (d < best) {
                        best = d;
                    }
                }

                keys[i] = best + random.nextFloat() * 9.0F;
            }

            // Rank, so a stage's share of texels is exact whatever the texture's shape.
            var index = new Integer[keys.length];

            for (int i = 0; i < index.length; i++) {
                index[i] = i;
            }

            Arrays.sort(index, (a, b) -> Float.compare(keys[a], keys[b]));

            for (int rank = 0; rank < index.length; rank++) {
                order[cells.get(index[rank])] = rank / (float) index.length;
            }

            return order;
        }

        @Nullable
        Stage stage(BloodType blood, int stage, long now) {
            if (state != READY) {
                return null;
            }

            var look = blood.damageLook();
            var key = look.ordinal() << 25 | (blood.glow() ? 1 << 24 : 0) | blood.color();
            var stages = made.get(key);

            if (stages == null) {
                stages = new Made[4];
                made.put(key, stages);
            }

            var slot = Math.min(3, Math.max(0, stage - 1));
            var entry = stages[slot];

            if (entry == null) {
                var tick = now / 50;

                if (tick != makeTick) {
                    makeTick = tick;
                    makesLeft = MAKES_PER_TICK;
                }

                if (makesLeft <= 0) {
                    return null;
                }

                makesLeft--;
                entry = make(look, blood.color(), slot);
                stages[slot] = entry;
            }

            entry.lastUsed = now;
            return entry.stage;
        }

        private Made make(BloodType.DamageLook look, int color, int slot) {
            var image = new NativeImage(width, height, true);
            var r = color >> 16 & 0xFF;
            var g = color >> 8 & 0xFF;
            var b = color & 0xFF;

            if (look == BloodType.DamageLook.CRACKS) {
                var show = CRACK_SHOW[slot];

                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        var i = y * width + x;
                        var t = (y % TILE) * TILE + (x % TILE);

                        if (!solid[i] || CRACK_TILE.order[t] > show) {
                            continue;
                        }

                        var tone = CRACK_TILE.tone[t];
                        var alpha = tone < LIP ? 255 : (tone < SHINE ? 128 : 230);
                        image.setPixelRGBA(x, y, abgr(alpha, scale(r, tone), scale(g, tone), scale(b, tone)));
                    }
                }
            } else {
                var cover = BLOOD_COVER[slot];

                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        var i = y * width + x;

                        if (!(bloodOrder[i] < cover)) {
                            continue;
                        }

                        // The rim of each splat a shade darker, like vanilla's own edge shading.
                        var rim = !covered(x - 1, y, cover) || !covered(x + 1, y, cover)
                            || !covered(x, y - 1, cover) || !covered(x, y + 1, cover);

                        image.setPixelRGBA(
                            x,
                            y,
                            rim ? abgr(190, scale(r, 0.66F), scale(g, 0.66F), scale(b, 0.66F)) : abgr(140, r, g, b)
                        );
                    }
                }
            }

            var coverage = AzGlowCoverage.forMask(image);
            var location = nextLocation();
            // Uploads now; this runs on the render thread.
            Minecraft.getInstance().getTextureManager().register(location, new DynamicTexture(image));
            return new Made(new Stage(location, coverage));
        }

        private boolean covered(int x, int y, float cover) {
            return x >= 0 && y >= 0 && x < width && y < height && bloodOrder[y * width + x] < cover;
        }

        void releaseIdle(long now) {
            for (var stages : made.values()) {
                for (int i = 0; i < stages.length; i++) {
                    if (stages[i] != null && now - stages[i].lastUsed > IDLE_MILLIS) {
                        Minecraft.getInstance().getTextureManager().release(stages[i].stage.texture());
                        stages[i] = null;
                    }
                }
            }
        }

        void release() {
            for (var stages : made.values()) {
                for (var entry : stages) {
                    if (entry != null) {
                        Minecraft.getInstance().getTextureManager().release(entry.stage.texture());
                    }
                }
            }

            made.clear();
        }
    }

    private static final class Made {

        final Stage stage;

        long lastUsed;

        Made(Stage stage) {
            this.stage = stage;
        }
    }

    private static int scale(int channel, float tone) {
        return Math.min(255, (int) (channel * tone));
    }

    /** {@code NativeImage} pixels are ABGR on this version. */
    private static int abgr(int a, int r, int g, int b) {
        return a << 24 | b << 16 | g << 8 | r;
    }

    /**
     * One 16x16 tile of cracks that wraps without seams. They grow from the middle like the block-breaking cracks, so a
     * later stage keeps every crack of the stage before and adds more. Lines stay one pixel wide: a crack stops before
     * it would touch another.
     */
    private static final class CrackTile {

        /** When each pixel appears, 0 to 1; 2 = never. */
        final float[] order = new float[TILE * TILE];

        final float[] tone = new float[TILE * TILE];

        private int count;

        static CrackTile grow(long seed) {
            var tile = new CrackTile();
            Arrays.fill(tile.order, Float.MAX_VALUE);
            var random = new Random(seed);
            var lineTones = new float[] { 0.55F, 0.7F, 0.85F, 1.0F, 0.7F };
            tile.put(8, 8, 0.5F);

            // x, y, dx, dy, length
            var fronts = new ArrayList<int[]>();
            fronts.add(new int[] { 9, 8, 1, 0, 0 });
            fronts.add(new int[] { 7, 8, -1, 0, 0 });
            fronts.add(new int[] { 8, 9, 0, 1, 0 });
            fronts.add(new int[] { 8, 7, 0, -1, 0 });
            java.util.Collections.shuffle(fronts, random);

            for (int step = 0; step < 500 && !fronts.isEmpty(); step++) {
                var i = random.nextInt(fronts.size());
                var f = fronts.get(i);
                int x = f[0], y = f[1], dx = f[2], dy = f[3], length = f[4];
                tile.put(x, y, lineTones[random.nextInt(lineTones.length)]);

                if (random.nextFloat() < 0.12F) {
                    tile.put(x + dy, y + dx, LIP);
                }

                if (random.nextFloat() < 0.3F) {
                    switch (random.nextInt(3)) {
                        case 1 -> {
                            var t = dx;
                            dx = dy;
                            dy = t;
                        }
                        case 2 -> {
                            var t = dx;
                            dx = -dy;
                            dy = -t;
                        }
                        default -> {}
                    }
                }

                if (random.nextFloat() < 0.14F && fronts.size() < 12) {
                    fronts.add(new int[] { x + dy, y + dx, dy, dx, 0 });
                }

                var nx = x + dx;
                var ny = y + dy;
                var crowd = 0;

                for (var side : new int[][] { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) {
                    if ((nx + side[0] != x || ny + side[1] != y) && tile.taken(nx + side[0], ny + side[1])) {
                        crowd++;
                    }
                }

                if (tile.taken(nx, ny) || crowd > 0 || random.nextFloat() < 0.02F || length > 18) {
                    fronts.remove(i);
                    continue;
                }

                f[0] = nx;
                f[1] = ny;
                f[2] = dx;
                f[3] = dy;
                f[4] = length + 1;
            }

            // A few bright highlight dots beside the line.
            var seen = 0;

            for (int t = 0; t < tile.order.length; t++) {
                if (tile.order[t] != Float.MAX_VALUE && seen++ % 9 == 0) {
                    var below = ((t / TILE + 1) % TILE) * TILE + t % TILE;

                    if (tile.order[below] == Float.MAX_VALUE) {
                        tile.order[below] = tile.order[t];
                        tile.tone[below] = SHINE;
                    }
                }
            }

            for (int t = 0; t < tile.order.length; t++) {
                tile.order[t] = tile.order[t] == Float.MAX_VALUE ? 2.0F : tile.order[t] / Math.max(1, tile.count - 1);
            }

            return tile;
        }

        private int wrap(int v) {
            return Math.floorMod(v, TILE);
        }

        boolean taken(int x, int y) {
            return order[wrap(y) * TILE + wrap(x)] != Float.MAX_VALUE;
        }

        void put(int x, int y, float tone) {
            var at = wrap(y) * TILE + wrap(x);

            if (order[at] == Float.MAX_VALUE) {
                order[at] = count++;
                this.tone[at] = tone;
            }
        }
    }
}
