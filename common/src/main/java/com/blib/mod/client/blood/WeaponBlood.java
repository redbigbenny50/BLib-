package com.blib.mod.client.blood;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.common.blood.v1.BloodType;
import com.blib.internal.client.animation.molang.AzMolangQueryContext;
import com.blib.mod.BLib;

/**
 * A melee weapon gets bloodier with each hit, wearing off over minutes and washing off in water. Drawn as a second pass
 * through a mask made from the weapon's texture, so blood stays inside its outline. Kept client side per holder, never
 * on the item, so stacking and storage are unaffected.
 */
public final class WeaponBlood {

    /** Coverage steps; each has its own mask. */
    private static final int STEPS = 3;

    /**
     * The most of a weapon's painted pixels blood may ever cover; each step gets its share (20%, 40%, 60%).
     */
    private static final float MAX_COVERAGE = 0.6F;

    /**
     * Masks are made no bigger than this on a side, whatever the weapon's texture. The mask is drawn with the model's
     * own 0..1 texture coordinates, so its size doesn't have to match, and a gun with a 1024 texture would otherwise
     * get a 4 MB mask per step and a paint that took seconds, freezing the game the first time it drew blood.
     */
    private static final int MASK_MAX = 128;

    private static final class Bloody {

        final BloodType type;

        float coverage;

        long born;

        long until;

        Bloody(BloodType type) {
            this.type = type;
        }
    }

    // Per holder, blood keyed by the item for the main hand, or by OffHand(item) for the off hand.
    private static final Int2ObjectOpenHashMap<Map<Object, Bloody>> HOLDERS = new Int2ObjectOpenHashMap<>();

    /** The key for an off-hand weapon, so a dual-wielded pair keeps separate blood. */
    private record OffHand(Item item) {}

    private static Object key(InteractionHand hand, Item item) {
        return hand == InteractionHand.OFF_HAND ? new OffHand(item) : item;
    }

    /** A mask's cache key: the art it was cut from and the blood step. A record, so no string is built per frame. */
    private record MaskKey(
        ResourceLocation texture,
        int step
    ) {}

    private static final Map<MaskKey, ResourceLocation> MASKS = new HashMap<>();

    private static final RandomSource RANDOM = RandomSource.create();

    private WeaponBlood() {}

    /**
     * Full blood within this many blocks (melee, a shot point blank); past it, less with distance, down to a quarter at
     * {@code HitResolver.WEAPON_BLOOD_RANGE}. Beyond that the server sends no attacker at all.
     */
    private static final double FULL_BLOOD_RANGE = com.blib.mod.common.blood.HitResolver.FULL_BLOOD_RANGE;

    static void onHit(LivingEntity attacker, InteractionHand hand, LivingEntity victim, BloodType type, float damage) {
        var distance = Math.sqrt(attacker.distanceToSqr(victim));
        var range = com.blib.mod.common.blood.HitResolver.WEAPON_BLOOD_RANGE;

        if (distance > range) {
            return;
        }

        var share = distance <= FULL_BLOOD_RANGE
            ? 1.0F
            : (float) (1.0 - 0.75 * (distance - FULL_BLOOD_RANGE) / (range - FULL_BLOOD_RANGE));

        // The hand the server says struck; an off-hand strike (the dual-wield dagger) bloodies the off-hand weapon.
        var stack = attacker.getItemInHand(hand);

        if (stack.isEmpty()) {
            return;
        }

        var now = attacker.level().getGameTime();
        var perItem = HOLDERS.computeIfAbsent(attacker.getId(), id -> new HashMap<>());
        var key = key(hand, stack.getItem());
        var bloody = perItem.get(key);

        if (bloody == null || bloody.type != type) {
            bloody = new Bloody(type);
            perItem.put(key, bloody);
        }

        bloody.coverage = Math.min(1.0F, bloody.coverage + (0.2F + damage * 0.03F) * share);
        bloody.born = now;
        bloody.until = now + BloodConfig.weaponSeconds * 20L;
    }

    /**
     * The blood the server kept for this holder's weapon, told when the holder comes into view or this player logs back
     * in. Never lowers what is already on it.
     *
     * @param born the game time of the last hit that bloodied it
     */
    static void onSync(int holder, ResourceLocation itemId, boolean offHand, BloodType type, float coverage, long born, long now) {
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(itemId).orElse(null);
        var until = born + BloodConfig.weaponSeconds * 20L;

        if (item == null || now >= until || coverage <= 0.0F) {
            return;
        }

        var perItem = HOLDERS.computeIfAbsent(holder, id -> new HashMap<>());
        var key = key(offHand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND, item);
        var bloody = perItem.get(key);

        if (bloody == null || bloody.type != type) {
            bloody = new Bloody(type);
            perItem.put(key, bloody);
        }

        if (coverage >= bloody.coverage) {
            bloody.coverage = Math.min(1.0F, coverage);
            bloody.born = born;
            bloody.until = until;
        }
    }

    static void tick(ClientLevel level) {
        if (HOLDERS.isEmpty()) {
            return;
        }

        if (!BloodConfig.weaponBlood) {
            HOLDERS.clear();
            return;
        }

        var now = level.getGameTime();
        var iterator = HOLDERS.int2ObjectEntrySet().fastIterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();
            var holder = level.getEntity(entry.getIntKey());

            // Water Washes off: a swim keeps the blood on the weapon.
            if (holder == null || BloodConfig.water && holder.isInWater()) {
                iterator.remove();
                continue;
            }

            entry.getValue().values().removeIf(bloody -> now >= bloody.until);

            if (entry.getValue().isEmpty()) {
                iterator.remove();
            }
        }
    }

    static void clear() {
        HOLDERS.clear();
        releaseMasks();
    }

    /** Frees the masks cut from item art, so they are cut again from the current resource packs. */
    static void releaseMasks() {
        var textures = Minecraft.getInstance().getTextureManager();

        for (var id : MASKS.values()) {
            if (id != null) {
                textures.release(id);
            }
        }

        MASKS.clear();
    }

    /** The blood on this stack as its holder is drawing it, or null. */
    private static @Nullable Bloody find(ItemStack stack) {
        if (HOLDERS.isEmpty() || !BloodClient.shows() || stack.isEmpty()) {
            return null;
        }

        var holder = AzMolangQueryContext.INSTANCE.itemHolder();

        if (holder == null) {
            return null;
        }

        // The held stack itself; first person can draw a copy for a frame while the item swaps, hence the fallback.
        InteractionHand hand;

        if (holder.getMainHandItem() == stack) {
            hand = InteractionHand.MAIN_HAND;
        } else if (holder.getOffhandItem() == stack) {
            hand = InteractionHand.OFF_HAND;
        } else if (ItemStack.isSameItem(holder.getMainHandItem(), stack)) {
            hand = InteractionHand.MAIN_HAND;
        } else if (ItemStack.isSameItem(holder.getOffhandItem(), stack)) {
            hand = InteractionHand.OFF_HAND;
        } else {
            return null;
        }

        var perItem = HOLDERS.get(holder.getId());
        return perItem == null ? null : perItem.get(key(hand, stack.getItem()));
    }

    private static int argb(Bloody bloody, long now) {
        var dryness = Mth.clamp((now - bloody.born) / (float) BloodClient.dryTicks(bloody.type), 0.0F, 1.0F);
        var color = StainStore.lerpColor(bloody.type.color(), bloody.type.dried(), dryness);
        // The last fifth of its time it fades away.
        var left = (bloody.until - now) / (float) (BloodConfig.weaponSeconds * 20L);
        var alpha = (int) (Mth.clamp(left * 5.0F, 0.0F, 1.0F) * 235.0F);
        return alpha << 24 | color;
    }

    private static int step(Bloody bloody) {
        return Mth.clamp((int) Math.ceil(bloody.coverage * STEPS), 1, STEPS);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Items with the game's own models
    // ------------------------------------------------------------------------------------------------------------

    /** Called right after the item's own quads are drawn, with the item's transforms still on the pose stack. */
    public static void renderVanilla(
        ItemStack stack,
        ItemDisplayContext context,
        PoseStack poseStack,
        MultiBufferSource buffers,
        int light,
        BakedModel model
    ) {
        if (!handContext(context)) {
            return;
        }

        var bloody = find(stack);

        if (bloody == null) {
            return;
        }

        var level = Minecraft.getInstance().level;

        if (level == null) {
            return;
        }

        var argb = argb(bloody, level.getGameTime());

        if ((argb >>> 24) < 4) {
            return;
        }

        var lit = bloody.type.glow() ? 0xF000F0 : light;
        var pose = poseStack.last();
        var random = RandomSource.create(42L);
        var step = step(bloody);

        for (var direction : Direction.values()) {
            random.setSeed(42L);
            drawQuads(model.getQuads(null, direction, random), pose, buffers, argb, lit, step);
        }

        random.setSeed(42L);
        drawQuads(model.getQuads(null, null, random), pose, buffers, argb, lit, step);
    }

    private static boolean handContext(ItemDisplayContext context) {
        return context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
            || context == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
            || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
            || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
    }

    private static void drawQuads(
        java.util.List<BakedQuad> quads,
        PoseStack.Pose pose,
        MultiBufferSource buffers,
        int argb,
        int light,
        int step
    ) {
        var a = argb >>> 24;
        var r = argb >> 16 & 0xFF;
        var g = argb >> 8 & 0xFF;
        var b = argb & 0xFF;

        for (var quad : quads) {
            var sprite = quad.getSprite();
            var mask = spriteMask(sprite, step);

            if (mask == null) {
                continue;
            }

            var consumer = buffers.getBuffer(RenderType.entityTranslucent(mask));
            var data = quad.getVertices();
            var stride = data.length / 4;
            var du = sprite.getU1() - sprite.getU0();
            var dv = sprite.getV1() - sprite.getV0();

            for (var i = 0; i < 4; i++) {
                var o = i * stride;
                var x = Float.intBitsToFloat(data[o]);
                var y = Float.intBitsToFloat(data[o + 1]);
                var z = Float.intBitsToFloat(data[o + 2]);
                var u = (Float.intBitsToFloat(data[o + 4]) - sprite.getU0()) / du;
                var v = (Float.intBitsToFloat(data[o + 5]) - sprite.getV0()) / dv;
                var normal = quad.getDirection().getNormal();
                consumer.addVertex(pose, x, y, z)
                    .setColor(r, g, b, a)
                    .setUv(u, v)
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(light)
                    .setNormal(pose, normal.getX(), normal.getY(), normal.getZ());
            }
        }
    }

    private static @Nullable ResourceLocation spriteMask(TextureAtlasSprite sprite, int step) {
        var contents = sprite.contents();
        var key = new MaskKey(contents.name(), step);
        var cached = MASKS.get(key);

        if (cached != null || MASKS.containsKey(key)) {
            return cached;
        }

        var width = contents.width();
        var height = contents.height();
        var size = maskSize(width, height);
        var image = new NativeImage(size[0], size[1], true);
        var any = paint(
            image,
            size[0],
            size[1],
            contents.name().hashCode(),
            step,
            (x, y) -> !contents.isTransparent(0, x * width / size[0], y * height / size[1])
        );
        return register(key, image, any);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Items drawn with BLib models
    // ------------------------------------------------------------------------------------------------------------

    /** Called by the BLib render pipeline after an item's model and layers are drawn. */
    public static <K, T> void renderAz(AzRendererPipelineContext<K, T> context) {
        if (!(context.animatable() instanceof ItemStack stack)) {
            return;
        }

        var display = AzMolangQueryContext.INSTANCE.itemDisplayContext();

        if (display != null && !handContext(display)) {
            return;
        }

        var bloody = find(stack);
        var level = Minecraft.getInstance().level;

        if (bloody == null || level == null) {
            return;
        }

        var pipeline = context.rendererPipeline();
        var texture = pipeline.config().textureLocation(context.currentEntity(), context.animatable());

        if (texture == null) {
            return;
        }

        var mask = textureMask(texture, step(bloody));

        if (mask == null) {
            return;
        }

        var argb = argb(bloody, level.getGameTime());

        if ((argb >>> 24) < 4) {
            return;
        }

        var previousType = context.renderType();
        var previousConsumer = context.vertexConsumer();
        var previousColor = context.renderColor();
        var previousLight = context.packedLight();
        var renderType = RenderType.entityTranslucent(mask);

        try {
            context.setRenderType(renderType);
            context.setVertexConsumer(context.multiBufferSource().getBuffer(renderType));
            context.setRenderColor(argb);

            if (bloody.type.glow()) {
                context.setPackedLight(0xF000F0);
            }

            pipeline.reRender(context);
        } finally {
            context.setRenderType(previousType);
            context.setVertexConsumer(previousConsumer);
            context.setRenderColor(previousColor);
            context.setPackedLight(previousLight);
        }
    }

    private static @Nullable ResourceLocation textureMask(ResourceLocation texture, int step) {
        var key = new MaskKey(texture, step);
        var cached = MASKS.get(key);

        if (cached != null || MASKS.containsKey(key)) {
            return cached;
        }

        try (var stream = Minecraft.getInstance().getResourceManager().open(texture); var source = NativeImage.read(stream)) {
            var width = source.getWidth();
            var height = source.getHeight();
            var size = maskSize(width, height);
            var image = new NativeImage(size[0], size[1], true);
            var any = paint(
                image,
                size[0],
                size[1],
                texture.hashCode(),
                step,
                (x, y) -> (source.getPixelRGBA(x * width / size[0], y * height / size[1]) >>> 24) > 16
            );
            return register(key, image, any);
        } catch (Exception e) {
            BLib.LOGGER.debug("[BLib] No blood mask for {}: {}", texture, e.getMessage());
            MASKS.put(key, null);
            return null;
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Masks
    // ------------------------------------------------------------------------------------------------------------

    /** The mask's size: the texture's own, shrunk to fit {@link #MASK_MAX} with its shape kept. */
    private static int[] maskSize(int width, int height) {
        var largest = Math.max(width, height);

        if (largest <= MASK_MAX) {
            return new int[] { width, height };
        }

        return new int[] { Math.max(1, width * MASK_MAX / largest), Math.max(1, height * MASK_MAX / largest) };
    }

    private interface Painted {

        boolean at(int x, int y);
    }

    /**
     * Blobs of blood over the painted pixels: more of them each step. A 16-texel item gets a handful near its top
     * right, where a held blade's edge and tip are drawn; a bigger texture gets blobs spread over it.
     */
    private static boolean paint(NativeImage image, int width, int height, int seed, int step, Painted painted) {
        var random = RandomSource.create(seed);
        var scale = Math.max(1.0F, Math.min(width, height) / 16.0F);
        var small = width <= 32 && height <= 32;
        var blobs = (small ? 3 : 6 + (int) (width * height / 1024.0F)) * step;
        var cx = new float[blobs];
        var cy = new float[blobs];
        var cr = new float[blobs];

        for (var i = 0; i < blobs; i++) {
            if (small) {
                // Towards the top right of the icon.
                cx[i] = width * (0.35F + random.nextFloat() * 0.65F);
                cy[i] = height * (random.nextFloat() * 0.65F);
            } else {
                cx[i] = random.nextFloat() * width;
                cy[i] = random.nextFloat() * height;
            }

            cr[i] = (1.2F + random.nextFloat() * 2.2F) * scale;
        }

        // Never more than this step's share of the painted pixels: blobs are laid one at a time and stop once the
        // cap is reached, so overlapping blobs can never turn the whole weapon red.
        var paintedCount = 0;

        for (var y = 0; y < height; y++) {
            for (var x = 0; x < width; x++) {
                if (painted.at(x, y)) {
                    paintedCount++;
                }
            }
        }

        var cap = (int) Math.ceil(paintedCount * MAX_COVERAGE * step / (float) STEPS);
        var blood = new boolean[width * height];
        var covered = 0;

        for (var i = 0; i < blobs && covered < cap; i++) {
            var x0 = Math.max(0, (int) Math.floor(cx[i] - cr[i]));
            var x1 = Math.min(width - 1, (int) Math.ceil(cx[i] + cr[i]));
            var y0 = Math.max(0, (int) Math.floor(cy[i] - cr[i]));
            var y1 = Math.min(height - 1, (int) Math.ceil(cy[i] + cr[i]));

            for (var y = y0; y <= y1 && covered < cap; y++) {
                for (var x = x0; x <= x1 && covered < cap; x++) {
                    var index = y * width + x;

                    if (blood[index] || !painted.at(x, y)) {
                        continue;
                    }

                    var dx = x + 0.5F - cx[i];
                    var dy = y + 0.5F - cy[i];

                    if (dx * dx + dy * dy <= cr[i] * cr[i]) {
                        blood[index] = true;
                        covered++;
                    }
                }
            }
        }

        for (var y = 0; y < height; y++) {
            for (var x = 0; x < width; x++) {
                var pixel = 0;

                if (blood[y * width + x]) {
                    // A little shade per pixel, so it reads as wet blood rather than paint.
                    var shade = 190 + random.nextInt(66);
                    pixel = 0xFF000000 | shade << 16 | shade << 8 | shade;
                }

                image.setPixelRGBA(x, y, pixel);
            }
        }

        return covered > 0;
    }

    private static @Nullable ResourceLocation register(MaskKey key, NativeImage image, boolean any) {
        if (!any) {
            image.close();
            MASKS.put(key, null);
            return null;
        }

        var id = ResourceLocation.fromNamespaceAndPath(
            BLib.MOD_ID,
            "blood_mask/" + Integer.toHexString(key.hashCode()) + "_" + MASKS.size()
        );
        Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(image));
        MASKS.put(key, id);
        return id;
    }
}
