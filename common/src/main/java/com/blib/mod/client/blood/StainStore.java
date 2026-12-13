package com.blib.mod.client.blood;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import com.blib.internal.client.shader.BLibShaders;

/**
 * Every stain in the player's world, meshed into one GPU buffer per 16x16x16 section and rebuilt only on change and
 * every two seconds (drying, light); spreading animates in the shader. Nothing is saved; {@link BloodReplay} restores
 * stains. With a shader pack on, stains use the game's cutout material instead of BLib's shader so the pack lights
 * them.
 */
final class StainStore {

    private static final int REBUILD_TICKS = 40;

    /** Sections rebuilt in one frame at most, so a big fight never stalls a frame. */
    private static final int REBUILDS_PER_FRAME = 6;

    /**
     * Stains one section holds at most; the oldest there go first. Keeps a mob farm's kill floor, where blood lands
     * every tick, from growing one section into thousands of stains that each rebuild and each landing would walk.
     */
    private static final int MAX_PER_SECTION = 256;

    /**
     * A section changed by a landing is rebuilt at most this often, so a constant stream of blood is not a rebuild
     * every frame.
     */
    private static final int MIN_REBUILD_GAP = 2;

    /** Stain re-meshing a frame may take, beyond its first rebuild: 1.5 ms. */
    private static final long REBUILD_BUDGET_NANOS = 1_500_000L;

    /** How long a stain takes to fade out when its time is up or its surface goes. */
    private static final int FADE_TICKS = 60;

    /** With the ordinary material a growing or thinning stain is never re-meshed more often than this. */
    private static final int MIN_STEP_TICKS = 3;

    /** Whether the section meshes were last built for the ordinary material. */
    private boolean standard;

    /** Whether the meshes were last built with blood hidden (only pools that belong to something, like acid). */
    private boolean hiddenBuild;

    /** Whether this frame's stains were already drawn at the early point, before the pack shades the world. */
    private boolean drawnEarly;

    /**
     * Set while a section is meshed with the ordinary material: how soon something in it will next show a different
     * frame (a pool grown a step, a fading stain a step thinner), or a huge number if nothing in it is changing. The
     * section is re-meshed then and not before, so a slow fade costs a re-mesh every second or two, not every tick.
     */
    private int stepTicks;

    /**
     * Whether the early call ran this frame, and what it decided, so the later call need not ask about the pack again.
     */
    private boolean earlyRan;

    private boolean earlyStandard;

    private static final class Section {

        final List<Stain> stains = new ArrayList<>();

        @Nullable
        VertexBuffer buffer;

        boolean dirty = true;

        long builtTick;

        long nextRebuild;

        final int originX;

        final int originY;

        final int originZ;

        Section(long key) {
            this.originX = SectionPos.sectionToBlockCoord(SectionPos.x(key));
            this.originY = SectionPos.sectionToBlockCoord(SectionPos.y(key));
            this.originZ = SectionPos.sectionToBlockCoord(SectionPos.z(key));
        }

        void close() {
            if (buffer != null) {
                buffer.close();
                buffer = null;
            }
        }
    }

    private final Long2ObjectOpenHashMap<Section> sections = new Long2ObjectOpenHashMap<>();

    /**
     * Every stain, oldest first, for the cap. Only ever added to at the back and taken from the front, so it stays in
     * age order; a stain removed elsewhere is just marked dead and skipped here. (The ageing pass used to rotate this
     * same queue, so the cap evicted whatever the rotation had reached, not the oldest.)
     */
    private final ArrayDeque<Stain> order = new ArrayDeque<>();

    /** The ageing pass's own rotation, a slice a tick. Dead stains drop out as it reaches them. */
    private final ArrayDeque<Stain> ageing = new ArrayDeque<>();

    /** Stains not yet removed; the two queues may still hold dead ones. */
    private int liveCount;

    /** Ceiling stains that may still drip, and fresh stains that give off a particle. */
    private final List<Stain> active = new ArrayList<>();

    private @Nullable ByteBufferBuilder bytes;

    private final RandomSource random = RandomSource.create();

    int size() {
        return liveCount;
    }

    void add(Stain stain) {
        var section = sections.computeIfAbsent(stain.section, Section::new);
        section.stains.add(stain);
        section.dirty = true;
        order.addLast(stain);
        ageing.addLast(stain);
        liveCount++;

        while (section.stains.size() > MAX_PER_SECTION) {
            remove(section.stains.get(0));
        }

        if ((stain.face == Direction.DOWN && stain.type.flows()) || stain.type.particle() != null || stain.type.acid()) {
            active.add(stain);
        }

        // Oldest first.
        while (liveCount > BloodConfig.maxStains && !order.isEmpty()) {
            detach(order.pollFirst());
        }

        // Dead entries left in the middle of the age order (section cap, lost surfaces) are swept out now and then,
        // in one pass, instead of a walk of the whole queue per removal.
        if (order.size() > liveCount * 2 + 256) {
            order.removeIf(dead -> dead.dead);
        }
    }

    void remove(@Nullable Stain stain) {
        if (stain == null) {
            return;
        }

        detach(stain);
    }

    /** Takes a stain out of its section; the caller sees to the age order. */
    private void detach(Stain stain) {
        if (stain.dead) {
            return;
        }

        stain.dead = true;
        liveCount--;
        var section = sections.get(stain.section);

        if (section != null) {
            section.stains.remove(stain);
            section.dirty = true;
        }
    }

    void markDirty(Stain stain) {
        var section = sections.get(stain.section);

        if (section != null) {
            section.dirty = true;
        }
    }

    void clear() {
        for (var section : sections.values()) {
            section.close();
        }

        sections.clear();
        order.clear();
        ageing.clear();
        liveCount = 0;
        active.clear();

        if (bytes != null) {
            bytes.close();
            bytes = null;
        }
    }

    /**
     * The stain lying on this face plane nearest to (x, y, z) within reach, of the given kinds, or null. Pools take in
     * the drops that land on them; footprints find the blood a foot stepped in.
     */
    @Nullable
    Stain near(Direction face, double x, double y, double z, double reach, boolean poolsOnly, long now) {
        var key = SectionPos.asLong(
            SectionPos.blockToSectionCoord(x),
            SectionPos.blockToSectionCoord(y),
            SectionPos.blockToSectionCoord(z)
        );
        var section = sections.get(key);

        if (section == null) {
            return null;
        }

        Stain best = null;
        var bestDistance = Double.MAX_VALUE;

        for (var stain : section.stains) {
            if (stain.face != face || stain.dead || (poolsOnly && stain.kind != Stain.POOL)) {
                continue;
            }

            var dn = switch (face.getAxis()) {
                case X -> stain.x - x;
                case Y -> stain.y - y;
                case Z -> stain.z - z;
            };

            if (Math.abs(dn) > 0.05) {
                continue;
            }

            var dx = stain.x - x;
            var dy = stain.y - y;
            var dz = stain.z - z;
            var distance = dx * dx + dy * dy + dz * dz;
            var r = reach + stain.extent() * (stain.kind == Stain.POOL ? stain.level(now) * 0.8 : 0.5);

            if (distance < r * r && distance < bestDistance) {
                best = stain;
                bestDistance = distance;
            }
        }

        return best;
    }

    /**
     * Whether a run hangs from within reach of (x, y, z) on this wall. Measured to the top of the run, where it hangs
     * from: its centre is half its length further down. Only the one section is looked at, like {@link #near}.
     */
    boolean hasRunFrom(Direction face, double x, double y, double z, double reach) {
        var section = sections.get(
            SectionPos.asLong(
                SectionPos.blockToSectionCoord(x),
                SectionPos.blockToSectionCoord(y),
                SectionPos.blockToSectionCoord(z)
            )
        );

        if (section == null) {
            return false;
        }

        for (var stain : section.stains) {
            if (stain.kind != Stain.RUN || stain.face != face || stain.dead) {
                continue;
            }

            var dx = stain.x - x;
            var dy = stain.y + stain.halfV - y;
            var dz = stain.z - z;

            if (dx * dx + dy * dy + dz * dz < reach * reach) {
                return true;
            }
        }

        return false;
    }

    void tick(ClientLevel level) {
        var now = level.getGameTime();
        var lifeTicks = BloodConfig.stainSeconds * 20L;
        var raining = level.isRaining();

        // Ageing: a stain past its time starts fading, and once faded it goes. Checked a slice at a time.
        var checks = Math.min(ageing.size(), 64);

        for (var i = 0; i < checks; i++) {
            // Taken off the front and put back on the end only if it stays, so a stain that goes costs nothing to
            // drop from the order (removing it from the middle would walk the whole queue).
            var stain = ageing.pollFirst();

            if (stain == null || stain.dead) {
                continue;
            }

            if (stain.fadeTicks > 0 && now - stain.fadeStart >= stain.fadeTicks) {
                detach(stain);
                continue;
            }

            ageing.addLast(stain);

            var age = now - stain.born;

            if (age > lifeTicks) {
                stain.fade(now, FADE_TICKS * 4);
            } else if (raining && BloodConfig.water && stain.face == Direction.UP && age > 200) {
                var above = BlockPos.containing(stain.x, stain.y + 0.1, stain.z);

                if (level.isRainingAt(above)) {
                    // Rain washes open floors in about a minute.
                    stain.fade(now, 1200);
                }
            }

            if (stain.owner >= 0) {
                var owner = level.getEntity(stain.owner);

                if (owner == null || !owner.isAlive()) {
                    stain.fade(now, FADE_TICKS);
                }
            }
        }

        tickActive(level, now);
    }

    private void tickActive(ClientLevel level, long now) {
        if (active.isEmpty()) {
            return;
        }

        // Dripping and fizzing: a slice each tick.
        var count = Math.min(active.size(), 24);

        for (var i = 0; i < count; i++) {
            var index = random.nextInt(active.size());
            var stain = active.get(index);
            var dryTicks = BloodClient.dryTicks(stain.type);

            if (stain.dead || now - stain.born > dryTicks) {
                active.set(index, active.get(active.size() - 1));
                active.remove(active.size() - 1);
                continue;
            }

            var wet = 1.0F - stain.dryness(now, dryTicks);

            if (stain.face == Direction.DOWN && stain.type.flows() && BloodConfig.drips && !BloodConfig.hidden && wet > 0.35F) {
                if (stain.nextDrip == 0) {
                    stain.nextDrip = now + 10 + random.nextInt(30);
                } else if (now >= stain.nextDrip) {
                    stain.nextDrip = now + (long) (20 + random.nextInt(60) / wet);
                    var dx = (random.nextFloat() - 0.5F) * stain.halfU;
                    var dz = (random.nextFloat() - 0.5F) * stain.halfV;
                    BloodClient.drip(level, stain.x + dx, stain.y - 0.03, stain.z + dz, stain.type);
                }
            }

            if (wet > 0.5F && random.nextInt(8) == 0) {
                emitFizz(level, stain);
            }
        }
    }

    /**
     * Acid hisses where it lies, and a type with its own particle gives it off while fresh. With Hide Blood on only a
     * stain that is still drawn (one with an owner, e.g. acid under its acid) smokes; hidden splatter gives off
     * nothing.
     */
    private void emitFizz(ClientLevel level, Stain stain) {
        if (BloodConfig.hidden && stain.owner < 0) {
            return;
        }

        var normal = stain.face.getNormal();
        var px = stain.x + normal.getX() * 0.05 + (random.nextFloat() - 0.5F) * stain.halfU;
        var py = stain.y + normal.getY() * 0.05;
        var pz = stain.z + normal.getZ() * 0.05 + (random.nextFloat() - 0.5F) * stain.halfV;

        if (stain.type.particle() != null && !BloodConfig.hidden) {
            var type = BuiltInRegistries.PARTICLE_TYPE.get(stain.type.particle());

            if (type instanceof ParticleOptions options) {
                level.addParticle(options, px, py, pz, 0.0, 0.01, 0.0);
            }
        }

        if (stain.type.acid()) {
            level.addParticle(ParticleTypes.SMOKE, px, py, pz, 0.0, 0.02, 0.0);
        }
    }

    /**
     * @param early called from the point after the world's solid things and before a shader pack shades them; only the
     *              ordinary material draws there, because that is where a pack expects solid things to be drawn. The
     *              later call (just before translucent terrain) draws BLib's own shader, or the ordinary material if
     *              the early point was never reached.
     */
    void render(ClientLevel level, Matrix4f view, Matrix4f projection, float partialTick, boolean early) {
        // No blood anywhere: nothing is asked of the shader mod and nothing is drawn.
        if (sections.isEmpty()) {
            earlyRan = false;
            drawnEarly = false;
            return;
        }

        boolean wantStandard;

        if (!early && earlyRan) {
            wantStandard = earlyStandard;
        } else {
            wantStandard = BloodConfig.packLighting
                && com.blib.internal.client.posteffect.BLibIrisCompat.isShaderPackActive()
                && BloodSprites.plainTexture() != null;
        }

        if (early) {
            earlyRan = true;
            earlyStandard = wantStandard;
            drawnEarly = wantStandard;

            if (!wantStandard) {
                return;
            }
        } else {
            earlyRan = false;

            if (drawnEarly) {
                drawnEarly = false;
                return;
            }
        }

        if (wantStandard != standard || BloodConfig.hidden != hiddenBuild) {
            // Meshes built the other way cannot be drawn this way: drop them and build afresh, a few a frame.
            standard = wantStandard;
            hiddenBuild = BloodConfig.hidden;

            for (var section : sections.values()) {
                section.close();
                section.dirty = true;
                section.builtTick = 0;
            }
        }

        var shader = standard ? null : BLibShaders.BLOOD_STAIN.instance();

        if (!standard && shader == null) {
            return;
        }

        var minecraft = Minecraft.getInstance();
        var camera = minecraft.gameRenderer.getMainCamera().getPosition();
        var now = level.getGameTime();
        var maxDistance = BloodConfig.renderDistance + 16.0;
        var maxDistanceSq = maxDistance * maxDistance;
        var rebuilds = 0;
        var frameStart = System.nanoTime();

        // Rebuild what is due, nearest first would cost a sort; due order is fine at this rate.
        var iterator = sections.long2ObjectEntrySet().fastIterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();
            var section = entry.getValue();

            if (section.stains.isEmpty()) {
                section.close();
                iterator.remove();
                continue;
            }

            // And within a time budget: a burst into a crowd lands blood on several sections at once, each up to 256
            // stains to re-mesh. The first rebuild a frame always runs; after that only while the budget lasts, and
            // the rest wait a frame. Spread and drying run in the shader, so a late rebuild only delays a new stain.
            var overBudget = rebuilds > 0 && System.nanoTime() - frameStart > REBUILD_BUDGET_NANOS;

            if (
                !overBudget && rebuilds < REBUILDS_PER_FRAME
                    && (section.dirty && now - section.builtTick >= MIN_REBUILD_GAP || now >= section.nextRebuild)
            ) {
                var dx = section.originX + 8 - camera.x;
                var dy = section.originY + 8 - camera.y;
                var dz = section.originZ + 8 - camera.z;

                if (dx * dx + dy * dy + dz * dz <= maxDistanceSq) {
                    rebuild(level, section, now);
                    rebuilds++;
                }
            }
        }

        if (standard) {
            drawStandard(view, projection, camera, maxDistanceSq);
            return;
        }

        var lightTexture = minecraft.gameRenderer.lightTexture();
        lightTexture.turnOnLightLayer();
        RenderSystem.setShader(BLibShaders.BLOOD_STAIN::instance);
        RenderSystem.setShaderTexture(0, BloodSprites.TEXTURE);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enablePolygonOffset();
        RenderSystem.polygonOffset(-1.0F, -10.0F);
        shader.safeGetUniform("Spread").set(BloodSprites.spread());
        // Under a shader pack, switch off the pack's extra colour targets for the stain draws and restore them after,
        // or those pixels get garbage and are lit wrongly.
        var savedDrawBuffers = com.blib.internal.client.posteffect.BLibIrisCompat.isShaderPackActive()
            ? onlyFirstDrawBuffer()
            : null;

        try {
            for (var section : sections.values()) {
                if (section.buffer == null) {
                    continue;
                }

                var dx = section.originX + 8 - camera.x;
                var dy = section.originY + 8 - camera.y;
                var dz = section.originZ + 8 - camera.z;

                if (dx * dx + dy * dy + dz * dz > maxDistanceSq) {
                    continue;
                }

                var modelView = new Matrix4f(view).translate(
                    (float) (section.originX - camera.x),
                    (float) (section.originY - camera.y),
                    (float) (section.originZ - camera.z)
                );
                shader.safeGetUniform("BuiltAgo").set((float) (now - section.builtTick) + partialTick);
                section.buffer.bind();
                section.buffer.drawWithShader(modelView, projection, shader);
            }
        } finally {
            if (savedDrawBuffers != null) {
                org.lwjgl.opengl.GL30.glDrawBuffers(savedDrawBuffers);
            }

            VertexBuffer.unbind();
            RenderSystem.polygonOffset(0.0F, 0.0F);
            RenderSystem.disablePolygonOffset();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            lightTexture.turnOffLightLayer();
        }
    }

    /**
     * The stains through the game's ordinary cutout material. Under a shader pack that material is the pack's own, so
     * the stains are lit, shadowed and fogged as the pack does everything else. The render type sets up the texture,
     * light map and shader; only the decal's depth offset is added here.
     */
    private void drawStandard(Matrix4f view, Matrix4f projection, net.minecraft.world.phys.Vec3 camera, double maxDistanceSq) {
        var texture = BloodSprites.plainTexture();

        if (texture == null) {
            return;
        }

        var type = net.minecraft.client.renderer.RenderType.entityCutoutNoCull(texture);
        type.setupRenderState();
        RenderSystem.enablePolygonOffset();
        RenderSystem.polygonOffset(-1.0F, -10.0F);

        int[] savedDrawBuffers = null;

        try {
            var shader = RenderSystem.getShader();

            if (shader == null) {
                return;
            }

            // A pack swaps the game's shader for its own (a subclass), which writes every colour target the pack uses.
            // If for any reason the game's plain shader is still the one in hand, it only writes the first, so the
            // others are switched off for these draws, as they are for BLib's own shader, and nothing is corrupted.
            if (shader.getClass() == net.minecraft.client.renderer.ShaderInstance.class) {
                savedDrawBuffers = onlyFirstDrawBuffer();
            }

            for (var section : sections.values()) {
                if (section.buffer == null) {
                    continue;
                }

                var dx = section.originX + 8 - camera.x;
                var dy = section.originY + 8 - camera.y;
                var dz = section.originZ + 8 - camera.z;

                if (dx * dx + dy * dy + dz * dz > maxDistanceSq) {
                    continue;
                }

                var modelView = new Matrix4f(view).translate(
                    (float) (section.originX - camera.x),
                    (float) (section.originY - camera.y),
                    (float) (section.originZ - camera.z)
                );
                section.buffer.bind();
                section.buffer.drawWithShader(modelView, projection, shader);
            }
        } finally {
            if (savedDrawBuffers != null) {
                org.lwjgl.opengl.GL30.glDrawBuffers(savedDrawBuffers);
            }

            VertexBuffer.unbind();
            RenderSystem.polygonOffset(0.0F, 0.0F);
            RenderSystem.disablePolygonOffset();
            type.clearRenderState();
        }
    }

    /**
     * Limits drawing to the bound framebuffer's first colour target and returns what was set before, or null when the
     * framebuffer only had one (nothing to change, nothing to put back).
     */
    private static int @Nullable [] onlyFirstDrawBuffer() {
        var max = Math.min(8, org.lwjgl.opengl.GL30.glGetInteger(org.lwjgl.opengl.GL30.GL_MAX_DRAW_BUFFERS));
        var count = 0;
        var saved = new int[max];

        for (int i = 0; i < max; i++) {
            saved[i] = org.lwjgl.opengl.GL30.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_BUFFER0 + i);

            if (saved[i] != org.lwjgl.opengl.GL30.GL_NONE) {
                count = i + 1;
            }
        }

        if (count <= 1) {
            return null;
        }

        var only = new int[count];
        java.util.Arrays.fill(only, org.lwjgl.opengl.GL30.GL_NONE);
        only[0] = saved[0];
        org.lwjgl.opengl.GL30.glDrawBuffers(only);
        return java.util.Arrays.copyOf(saved, count);
    }

    private void rebuild(ClientLevel level, Section section, long now) {
        section.dirty = false;
        section.nextRebuild = now + REBUILD_TICKS + random.nextInt(10);
        section.builtTick = now;

        if (bytes == null) {
            bytes = new ByteBufferBuilder(1 << 16);
        }

        var builder = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
        var lost = new ArrayList<Stain>();
        stepTicks = Integer.MAX_VALUE;

        for (var stain : section.stains) {
            if (!emit(level, section, stain, builder, now)) {
                lost.add(stain);
            }
        }

        if (stepTicks != Integer.MAX_VALUE) {
            section.nextRebuild = Math.min(section.nextRebuild, now + Math.max(MIN_STEP_TICKS, stepTicks));
        }

        for (var stain : lost) {
            remove(stain);
        }

        var mesh = builder.build();

        if (mesh == null) {
            section.close();
            return;
        }

        if (section.buffer == null) {
            section.buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        }

        section.buffer.bind();
        section.buffer.upload(mesh);
        VertexBuffer.unbind();
    }

    /** @return false when the stain has lost its surface or been washed away and should go */
    private boolean emit(ClientLevel level, Section section, Stain stain, BufferBuilder builder, long now) {
        var type = stain.type;
        var front = BlockPos.containing(
            stain.x + stain.face.getStepX() * 0.01,
            stain.y + stain.face.getStepY() * 0.01,
            stain.z + stain.face.getStepZ() * 0.01
        );

        // Under water the blood has washed off into it (Water Washes); lava always burns it away.
        var fluid = level.getFluidState(front);

        if (fluid.is(FluidTags.LAVA) || BloodConfig.water && fluid.is(FluidTags.WATER)) {
            return false;
        }

        // Blood hidden: only a pool that belongs to something (acid under its acid) is still drawn.
        if (hiddenBuild && stain.owner < 0) {
            return true;
        }

        var dryTicks = BloodClient.dryTicks(type);
        var dryness = stain.dryness(now, dryTicks);
        var color = lerpColor(type.color(), type.dried(), dryness);
        var alpha = stain.opacity;

        if (stain.fadeTicks > 0) {
            alpha *= 1.0F - Mth.clamp((now - stain.fadeStart) / (float) stain.fadeTicks, 0.0F, 1.0F);

            if (alpha <= 0.01F) {
                return false;
            }
        }

        var r = (color >> 16 & 0xFF) / 255.0F;
        var g = (color >> 8 & 0xFF) / 255.0F;
        var b = (color & 0xFF) / 255.0F;

        if (standard) {
            return emitStandard(level, section, stain, builder, now, r, g, b, alpha);
        }

        var wet = type.acid() ? 0.0F : 1.0F - dryness;
        var rampStart = 0;
        var rampTicks = 0;
        var levelFrom = -1.0F;
        var levelTo = -1.0F;

        if (stain.spreads()) {
            var ramping = stain.rampTicks != 0 && now - stain.rampStart < Math.abs(stain.rampTicks);

            if (ramping) {
                rampStart = (int) Mth.clamp(stain.rampStart - now, -32000, 0);
                rampTicks = stain.rampTicks;
                levelFrom = stain.levelFrom;
                levelTo = stain.levelTo;
            } else {
                levelFrom = levelTo = stain.levelTo;
            }
        }

        return StainMesher.emit(
            stain,
            builder,
            level,
            section.originX,
            section.originY,
            section.originZ,
            r,
            g,
            b,
            alpha,
            rampStart,
            rampTicks,
            levelFrom,
            levelTo,
            wet,
            false,
            0
        );
    }

    /**
     * One stain for the ordinary material: how much of it shows (how far it has spread, thinned by its fading and its
     * faintness) picks the frame of the plain sheet. The sheet's grey is the blood's own colour at 0.625, as in BLib's
     * shader, so the colour is lifted to match.
     */
    private boolean emitStandard(
        ClientLevel level,
        Section section,
        Stain stain,
        BufferBuilder builder,
        long now,
        float r,
        float g,
        float b,
        float alpha
    ) {
        var showing = 1.0F;

        if (stain.spreads()) {
            showing = BloodSprites.SPREAD_SHARE * stain.level(now) + (1.0F - BloodSprites.SPREAD_SHARE);

            if (stain.rampTicks != 0 && now - stain.rampStart < Math.abs(stain.rampTicks)) {
                // It crosses all the frames it will cross over its ramp: one step is about a sixteenth of it.
                stepTicks = Math.min(stepTicks, Math.abs(stain.rampTicks) / BloodSprites.FRAMES);
            }
        }

        // A stain at (nearly) full strength is whole; a fainter one, or one fading out, breaks up into specks.
        showing *= Math.min(1.0F, alpha / 0.9F);

        if (stain.fadeTicks > 0) {
            stepTicks = Math.min(stepTicks, stain.fadeTicks / BloodSprites.FRAMES);
        }

        var frame = BloodSprites.frame(showing);

        if (frame < 0) {
            // Nothing to draw yet (or any more), but its surface may still be there.
            return true;
        }

        return StainMesher.emit(
            stain,
            builder,
            level,
            section.originX,
            section.originY,
            section.originZ,
            Math.min(1.0F, r * 1.6F),
            Math.min(1.0F, g * 1.6F),
            Math.min(1.0F, b * 1.6F),
            1.0F,
            0,
            0,
            -1.0F,
            -1.0F,
            0.0F,
            true,
            frame
        );
    }

    static int lerpColor(int a, int b, float t) {
        var r = (int) ((a >> 16 & 0xFF) * (1.0F - t) + (b >> 16 & 0xFF) * t);
        var g = (int) ((a >> 8 & 0xFF) * (1.0F - t) + (b >> 8 & 0xFF) * t);
        var bl = (int) ((a & 0xFF) * (1.0F - t) + (b & 0xFF) * t);
        return r << 16 | g << 8 | bl;
    }
}
