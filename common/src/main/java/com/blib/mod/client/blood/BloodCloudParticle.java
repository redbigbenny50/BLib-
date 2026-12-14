package com.blib.mod.client.blood;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import org.jetbrains.annotations.NotNull;

import com.blib.api.common.blood.v1.BloodType;

/**
 * Blood that reaches water spreads into a slowly sinking cloud instead of vanishing. The game's own soft puff sprite,
 * tinted the blood's colour and faded out.
 */
final class BloodCloudParticle extends TextureSheetParticle {

    private static final ResourceLocation SPRITE = ResourceLocation.withDefaultNamespace("generic_6");

    /** Clouds alive at once, counted afresh each tick like the drops' count. */
    static int live;

    private static int ticked;

    private final BloodType type;

    private final float grow;

    BloodCloudParticle(ClientLevel level, double x, double y, double z, BloodType type, float texels) {
        super(level, x, y, z);
        this.type = type;
        this.lifetime = 60 + random.nextInt(60);
        this.quadSize = 0.05F + texels * 0.01F;
        this.grow = 0.004F + texels * 0.0015F;
        this.xd = (random.nextFloat() - 0.5F) * 0.01F;
        this.yd = -0.003F;
        this.zd = (random.nextFloat() - 0.5F) * 0.01F;
        this.hasPhysics = false;
        var color = type.color();
        this.setColor((color >> 16 & 0xFF) / 255.0F, (color >> 8 & 0xFF) / 255.0F, (color & 0xFF) / 255.0F);
        this.alpha = 0.6F;
        var atlas = (TextureAtlas) Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_PARTICLES);
        this.setSprite(atlas.getSprite(SPRITE));
        live++;
    }

    /** Once a tick, from BloodClient. */
    static void recount() {
        live = ticked;
        ticked = 0;
    }

    @Override
    public @NotNull ParticleRenderType getRenderType() {
        // Drawn before glass and water, so it stays visible behind windows.
        return com.blib.api.client.render.v1.particle.BLibParticleRenderTypes.TRANSLUCENT_BEHIND_GLASS;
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

        if (age++ >= lifetime || !level.getFluidState(BlockPos.containing(x, y, z)).is(FluidTags.WATER)) {
            remove();
            return;
        }

        x += xd;
        y += yd;
        z += zd;
        quadSize += grow;
        alpha = 0.6F * (1.0F - age / (float) lifetime);
    }
}
