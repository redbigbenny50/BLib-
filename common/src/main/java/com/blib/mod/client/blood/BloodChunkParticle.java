package com.blib.mod.client.blood;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import org.jetbrains.annotations.NotNull;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.blib.api.common.blood.v1.BloodType;

/**
 * A tumbling cube of gore thrown from a body torn apart: bounces, splats where it first hits, then shrinks away. Bone
 * chips leave no mark. Drawn on the block sheet so it needs no texture and shader packs light it normally.
 */
final class BloodChunkParticle extends Particle {

    /** Chunks alive at once; past this a body simply throws none. */
    static final int MAX_LIVE = 96;

    /** Counted afresh every tick from the chunks that ticked, like the drops' count. */
    static int live;

    private static int ticked;

    /** Corner signs of the cube's six faces, four corners each, and each face's shade. */
    private static final int[][] FACES = {
        { 0, 1, 3, 2 }, // -x
        { 4, 6, 7, 5 }, // +x
        { 0, 4, 5, 1 }, // -y
        { 2, 3, 7, 6 }, // +y
        { 0, 2, 6, 4 }, // -z
        { 1, 5, 7, 3 } // +z
    };

    private static final float[] FACE_SHADE = { 0.7F, 0.7F, 0.5F, 1.0F, 0.85F, 0.85F };

    private final BloodType type;

    private final TextureAtlasSprite sprite;

    private final float size;

    private final float u0;

    private final float v0;

    private final float u1;

    private final float v1;

    private float yaw;

    private float pitch;

    private float yawOld;

    private float pitchOld;

    private float yawSpin;

    private float pitchSpin;

    private boolean splashed;

    private final Quaternionf rotation = new Quaternionf();

    private final Vector3f corner = new Vector3f();

    private final float[] corners = new float[24];

    BloodChunkParticle(
        ClientLevel level,
        double x,
        double y,
        double z,
        double vx,
        double vy,
        double vz,
        BloodType type,
        float texels,
        boolean marks
    ) {
        super(level, x, y, z);
        this.type = type;
        // With no mark to leave, it counts as having left it already.
        this.splashed = !marks;
        this.size = texels / 16.0F;
        this.xd = vx;
        this.yd = vy;
        this.zd = vz;
        this.gravity = 1.0F;
        this.hasPhysics = true;
        this.lifetime = 140 + random.nextInt(80);
        this.setSize(size, size);

        // Flesh is the blood's own colour part way to dry, over a pale grainy block; bone keeps its own colour.
        var dry = !type.bleeds();
        var color = dry ? type.color() : StainStore.lerpColor(type.color(), type.dried(), 0.35F);
        var lift = dry ? 1.0F : 1.15F;
        this.rCol = Math.min(1.0F, (color >> 16 & 0xFF) / 255.0F * lift);
        this.gCol = Math.min(1.0F, (color >> 8 & 0xFF) / 255.0F * lift);
        this.bCol = Math.min(1.0F, (color & 0xFF) / 255.0F * lift);
        this.sprite = Minecraft.getInstance()
            .getBlockRenderer()
            .getBlockModelShaper()
            .getParticleIcon((dry ? Blocks.BONE_BLOCK : Blocks.WHITE_CONCRETE_POWDER).defaultBlockState());
        // A quarter of the block's texture, like the game's own block-break particles.
        var uo = random.nextInt(3) / 4.0F;
        var vo = random.nextInt(3) / 4.0F;
        this.u0 = sprite.getU(uo);
        this.u1 = sprite.getU(uo + 0.25F);
        this.v0 = sprite.getV(vo);
        this.v1 = sprite.getV(vo + 0.25F);
        this.yaw = random.nextFloat() * Mth.TWO_PI;
        this.pitch = random.nextFloat() * Mth.TWO_PI;
        this.yawOld = yaw;
        this.pitchOld = pitch;
        this.yawSpin = (random.nextFloat() - 0.5F) * 0.9F;
        this.pitchSpin = (random.nextFloat() - 0.5F) * 0.9F;
        live++;
    }

    /** Once a tick, from BloodClient. */
    static void recount() {
        live = ticked;
        ticked = 0;
    }

    @Override
    public @NotNull ParticleRenderType getRenderType() {
        return ParticleRenderType.TERRAIN_SHEET;
    }

    @Override
    protected int getLightColor(float partialTick) {
        return type.glow() ? 0xF000F0 : super.getLightColor(partialTick);
    }

    @Override
    public void tick() {
        xo = x;
        yo = y;
        zo = z;
        yawOld = yaw;
        pitchOld = pitch;
        ticked++;

        if (age++ >= lifetime) {
            remove();
            return;
        }

        if (!level.getFluidState(net.minecraft.core.BlockPos.containing(x, y, z)).isEmpty()) {
            // Sinks out of sight.
            remove();
            return;
        }

        yd -= 0.04 * gravity;
        var vx = xd;
        var vy = yd;
        var vz = zd;
        move(vx, vy, vz);
        var stoppedY = Math.abs(y - (yo + vy)) > 1.0E-4;
        var stoppedX = Math.abs(x - (xo + vx)) > 1.0E-4;
        var stoppedZ = Math.abs(z - (zo + vz)) > 1.0E-4;

        if (stoppedX || stoppedY || stoppedZ) {
            if (!splashed) {
                splashed = true;

                if (type.bleeds()) {
                    Direction face;

                    if (stoppedY) {
                        face = vy < 0 ? Direction.UP : Direction.DOWN;
                    } else if (stoppedX) {
                        face = vx > 0 ? Direction.WEST : Direction.EAST;
                    } else {
                        face = vz > 0 ? Direction.NORTH : Direction.SOUTH;
                    }

                    BloodClient.land(level, x, y, z, face, vx, vy, vz, type, 4.0F, false, level.getGameTime(), false);
                }
            }

            if (stoppedY) {
                // A hard landing bounces once or twice; a soft one stays down.
                yd = vy < -0.14 ? -vy * 0.3 : 0.0;
                xd *= 0.55;
                zd *= 0.55;
                yawSpin *= 0.5F;
                pitchSpin *= 0.5F;
            }

            if (stoppedX) {
                xd = -vx * 0.3;
            }

            if (stoppedZ) {
                zd = -vz * 0.3;
            }

            // Vanilla's move() stops a particle for good on its first blocked fall; clear that so the bounce and slide
            // set up above actually happen.
            ((com.blib.internal.mixin.ParticleAccessor_StoppedByCollision) (Object) this).blib$setStoppedByCollision(false);
        }

        if (onGround && Math.abs(yd) < 0.01) {
            xd *= 0.6;
            zd *= 0.6;
            yawSpin = 0.0F;
            pitchSpin = 0.0F;
        } else {
            xd *= 0.98;
            yd *= 0.98;
            zd *= 0.98;
            yaw += yawSpin;
            pitch += pitchSpin;
        }
    }

    @Override
    public void render(@NotNull VertexConsumer buffer, Camera camera, float partialTick) {
        var eye = camera.getPosition();
        // The last second it shrinks away.
        var shrink = Mth.clamp((lifetime - age - partialTick) / 20.0F, 0.0F, 1.0F);
        var half = size * 0.5F * shrink;

        if (half <= 0.001F) {
            return;
        }

        var cx = (float) (Mth.lerp(partialTick, xo, x) - eye.x);
        var cy = (float) (Mth.lerp(partialTick, yo, y) - eye.y) + half;
        var cz = (float) (Mth.lerp(partialTick, zo, z) - eye.z);
        rotation.identity().rotateY(Mth.lerp(partialTick, yawOld, yaw)).rotateX(Mth.lerp(partialTick, pitchOld, pitch));

        for (var i = 0; i < 8; i++) {
            corner.set((i & 4) != 0 ? half : -half, (i & 2) != 0 ? half : -half, (i & 1) != 0 ? half : -half);
            rotation.transform(corner);
            corners[i * 3] = cx + corner.x;
            corners[i * 3 + 1] = cy + corner.y;
            corners[i * 3 + 2] = cz + corner.z;
        }

        var light = getLightColor(partialTick);

        for (var f = 0; f < 6; f++) {
            var face = FACES[f];
            var shade = FACE_SHADE[f];
            var r = rCol * shade;
            var g = gCol * shade;
            var b = bCol * shade;
            // Both ways round, so a face shows whichever way the particle sheet happens to cull.
            vertex(buffer, face[0], u0, v1, r, g, b, light);
            vertex(buffer, face[1], u1, v1, r, g, b, light);
            vertex(buffer, face[2], u1, v0, r, g, b, light);
            vertex(buffer, face[3], u0, v0, r, g, b, light);
            vertex(buffer, face[3], u0, v0, r, g, b, light);
            vertex(buffer, face[2], u1, v0, r, g, b, light);
            vertex(buffer, face[1], u1, v1, r, g, b, light);
            vertex(buffer, face[0], u0, v1, r, g, b, light);
        }
    }

    private void vertex(VertexConsumer buffer, int index, float u, float v, float r, float g, float b, int light) {
        buffer.addVertex(corners[index * 3], corners[index * 3 + 1], corners[index * 3 + 2])
            .setUv(u, v)
            .setColor(r, g, b, 1.0F)
            .setLight(light);
    }
}
