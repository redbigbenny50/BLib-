package com.blib.internal.mixin;

import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Lets a particle clear vanilla's "stopped by collision" flag, which otherwise freezes it for good on its first floor
 * hit. BLib's gore chunks bounce and slide after landing (BloodChunkParticle).
 */
@Mixin(Particle.class)
public interface ParticleAccessor_StoppedByCollision {

    @Accessor("stoppedByCollision")
    void blib$setStoppedByCollision(boolean stopped);
}
