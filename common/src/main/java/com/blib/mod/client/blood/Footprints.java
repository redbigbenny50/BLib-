package com.blib.mod.client.blood;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;

import com.blib.api.common.blood.v1.BloodType;
import com.blib.mod.common.registry.init.BLibSoundEvents;

/**
 * Nov 26 - walking through wet blood leaves bloody prints for a few steps: many after a pool, a couple after a splat,
 * each fainter than the last. Players and mobs alike; prints are square for anything on two legs, paws for small
 * animals and hooves for big ones. They fade within half a minute.
 */
final class Footprints {

    private static final float RANGE = 24.0F;

    /** Prints fade out over this long. */
    private static final int FADE_TICKS = 600;

    private static final class Feet {

        double lastX;

        double lastZ;

        double travelled;

        int printsLeft;

        int printsMax;

        BloodType type;

        boolean left;
    }

    private static final Int2ObjectOpenHashMap<Feet> FEET = new Int2ObjectOpenHashMap<>();

    /**
     * One squelch every few ticks at most, however many feet are in a pool (a crowded pen would otherwise fill every
     * sound channel).
     */
    private static long lastStepSound;

    private Footprints() {}

    static void tick(ClientLevel level) {
        if (!BloodConfig.footprints) {
            FEET.clear();
            return;
        }

        var now = level.getGameTime();
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();

        for (var entity : level.entitiesForRendering()) {
            if (!(entity instanceof LivingEntity living) || !living.isAlive() || living.isSpectator()) {
                continue;
            }

            if (living.distanceToSqr(camera) > RANGE * RANGE) {
                FEET.remove(living.getId());
                continue;
            }

            var feet = FEET.get(living.getId());

            if (feet == null) {
                feet = new Feet();
                feet.lastX = living.getX();
                feet.lastZ = living.getZ();
                FEET.put(living.getId(), feet);
                continue;
            }

            var dx = living.getX() - feet.lastX;
            var dz = living.getZ() - feet.lastZ;
            feet.lastX = living.getX();
            feet.lastZ = living.getZ();

            if (!living.onGround() || living.isInWater()) {
                continue;
            }

            feet.travelled += Math.sqrt(dx * dx + dz * dz);
            var stride = Math.max(0.5F, living.getBbWidth() * 0.9F);

            if (feet.travelled < stride) {
                continue;
            }

            feet.travelled = 0.0;
            step(level, living, feet, now);
        }

        if (now % 100 == 0) {
            FEET.int2ObjectEntrySet().removeIf(entry -> level.getEntity(entry.getIntKey()) == null);
        }
    }

    private static void step(ClientLevel level, LivingEntity living, Feet feet, long now) {
        var floor = living.getY();
        var stepped = BloodClient.STAINS.near(Direction.UP, living.getX(), floor, living.getZ(), 0.25, false, now);

        if (stepped != null && stepped.kind != Stain.PRINT) {
            var wet = 1.0F - stepped.dryness(now, BloodClient.dryTicks(stepped.type));

            if (wet > 0.3F && stepped.type.flows()) {
                var prints = stepped.kind == Stain.POOL ? BloodConfig.footprintSteps : Math.min(2, BloodConfig.footprintSteps);

                if (prints > feet.printsLeft) {
                    feet.printsLeft = prints;
                    feet.printsMax = prints;
                    feet.type = stepped.type;
                }

                if (stepped.kind == Stain.POOL && now - lastStepSound >= 3) {
                    lastStepSound = now;
                    BloodClient.play(
                        level,
                        living.getX(),
                        floor,
                        living.getZ(),
                        BLibSoundEvents.BLOOD_STEP.get(),
                        0.2F,
                        0.9F + level.random.nextFloat() * 0.2F
                    );
                }

                // Standing in it: no print on top of the blood itself.
                return;
            }
        }

        if (feet.printsLeft <= 0 || feet.type == null) {
            return;
        }

        var width = living.getBbWidth();
        var kind = width >= 0.9F && living.getBbHeight() < width * 1.6F
            ? "print_hoof_big"
            : width < 0.7F && living.getBbHeight() < 1.0F ? "print_paw" : "print_square";
        var sprite = BloodSprites.random(kind, level.random);

        if (sprite == null) {
            return;
        }

        var yaw = living.getYRot() * Mth.DEG_TO_RAD;
        feet.left = !feet.left;
        var side = (feet.left ? 1.0F : -1.0F) * Math.min(0.3F, width * 0.22F);
        var x = living.getX() + Mth.cos(yaw) * side;
        var z = living.getZ() + Mth.sin(yaw) * side;
        var strength = feet.printsLeft / (float) Math.max(1, feet.printsMax);
        var stain = new Stain(
            Direction.UP,
            x,
            floor,
            z,
            yaw,
            sprite.w() / 32.0F,
            sprite.h() / 32.0F,
            sprite,
            feet.type,
            Stain.PRINT,
            now,
            0.35F + 0.55F * strength
        );
        stain.fade(now, FADE_TICKS);
        BloodClient.STAINS.add(stain);
        feet.printsLeft--;
    }

    static void clear() {
        FEET.clear();
        lastStepSound = 0;
    }
}
