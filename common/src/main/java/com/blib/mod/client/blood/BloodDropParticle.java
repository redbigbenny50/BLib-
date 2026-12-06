package com.blib.mod.client.blood;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.NotNull;

import com.blib.api.common.blood.v1.BloodType;

/**
 * Nov 26 - one drop of blood in the air. It flies under gravity and drag, and where it strikes a block it becomes a
 * stain shaped by how it struck: round where it fell straight on, stretched along its path where it glanced, a run down
 * a wall when it was big. In water it clouds, on lava it hisses. Drawn with the game's own drip sprite, tinted.
 * <p>
 * Plain particles carry no collision cost the game doesn't already pay, and the particle engine's own cap applies on
 * top of {@link BloodConfig#maxDroplets}.
 */
final class BloodDropParticle extends TextureSheetParticle {

    private static final ResourceLocation SPRITE = ResourceLocation.withDefaultNamespace("drip_fall");

    /**
     * Drops in the air: counted afresh every tick from the drops that ticked, so a drop the particle engine drops on
     * its own (its own cap) can never leave the count stuck high. New drops add to it until the next count.
     */
    static int live;

    private static int ticked;

    private final BloodType type;

    /** The drop's size in texels (16 to a block) - decides the stain it leaves. */
    private final float texels;

    private final boolean drip;

    BloodDropParticle(
        ClientLevel level,
        double x,
        double y,
        double z,
        double vx,
        double vy,
        double vz,
        BloodType type,
        float texels,
        boolean drip
    ) {
        super(level, x, y, z);
        this.type = type;
        this.texels = texels;
        this.drip = drip;
        this.xd = vx;
        this.yd = vy;
        this.zd = vz;
        this.gravity = 0.9F;
        this.friction = 0.985F;
        this.lifetime = 80;
        this.hasPhysics = true;
        // Dec 1 - [tester] "blood wasn't dripping down blocks visually but it would transfer from a block above to a
        // block below": the drops fell and left their stain, but nobody could see them fall. The drip sprite's drop is
        // only 2 of its 8 texels across, and the quad was sized as if the drop filled it - a ceiling drip came out
        // under one pixel wide, then darkened on top. The quad is now sized so the DROP is its own size in texels
        // (a 2-texel drip draws 2 pixels wide), capped so a big gout stays a drop, and in the blood's own colour.
        this.quadSize = Mth.clamp(texels / 8.0F, 0.0625F, 0.5F);
        this.setSize(0.02F, 0.02F);
        var color = type.color();
        this.setColor((color >> 16 & 0xFF) / 255.0F, (color >> 8 & 0xFF) / 255.0F, (color & 0xFF) / 255.0F);
        var atlas = (TextureAtlas) Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_PARTICLES);
        TextureAtlasSprite sprite = atlas.getSprite(SPRITE);
        this.setSprite(sprite);
        live++;
    }

    @Override
    public @NotNull ParticleRenderType getRenderType() {
        return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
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

        ticked++;

        if (age++ >= lifetime || live > BloodConfig.maxDroplets && age > 2) {
            gone();
            return;
        }

        var fluid = level.getFluidState(BlockPos.containing(x, y, z));

        if (fluid.is(FluidTags.WATER)) {
            if (BloodConfig.water) {
                BloodClient.cloud(level, x, y, z, type, texels);
            }

            gone();
            return;
        }

        if (fluid.is(FluidTags.LAVA)) {
            BloodClient.sizzle(level, x, y, z);
            gone();
            return;
        }

        yd -= 0.04 * gravity;
        var vx = xd;
        var vy = yd;
        var vz = zd;
        move(vx, vy, vz);

        // Which way was it stopped? Compare what it meant to move with what it did.
        Direction face = null;

        if (vy < 0 && Math.abs(y - (yo + vy)) > 1.0E-4) {
            face = Direction.UP;
        } else if (vy > 0 && Math.abs(y - (yo + vy)) > 1.0E-4) {
            face = Direction.DOWN;
        } else if (Math.abs(x - (xo + vx)) > 1.0E-4) {
            face = vx > 0 ? Direction.WEST : Direction.EAST;
        } else if (Math.abs(z - (zo + vz)) > 1.0E-4) {
            face = vz > 0 ? Direction.NORTH : Direction.SOUTH;
        }

        if (face != null) {
            BloodClient.land(level, this.x, this.y, this.z, face, vx, vy, vz, type, texels, drip, level.getGameTime(), false);
            gone();
            return;
        }

        xd *= friction;
        yd *= friction;
        zd *= friction;
    }

    private void gone() {
        remove();
    }

    /** Once a tick, from BloodClient. */
    static void recount() {
        live = ticked;
        ticked = 0;
    }
}
