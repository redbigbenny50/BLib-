package com.blib.mod.client.blood;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;

import com.blib.api.common.blood.v1.BloodType;
import com.blib.api.common.blood.v1.BloodTypeRegistry;

/**
 * Nov 26 - wounded mobs keep bleeding for a while after each hit, leaving a trail of drops as they move; a mob below a
 * third of its health keeps bleeding slowly.
 * <p>
 * Dec 6 - a mob with arrows stuck in it bleeds from them: a slow drip from one fixed spot on its body per arrow, for as
 * long as the arrows stay in. (The pool a dying mob leaves is laid by BloodClient now, from the server's note of the
 * killing blow, so it is there again after logging back in.)
 * </p>
 */
final class Bleeding {

    private static final RandomSource RANDOM = RandomSource.create();

    /** Below this share of its health a mob keeps bleeding slowly. */
    private static final float LOW_HEALTH = 0.35F;

    private static final float LOW_RANGE = 32.0F;

    private static final class Wound {

        BloodType type;

        int ticksLeft;

        float rate;

        /** Arrows stuck in it, as last looked at. */
        int arrows;

        Wound(BloodType type) {
            this.type = type;
        }
    }

    private static final Int2ObjectOpenHashMap<Wound> WOUNDS = new Int2ObjectOpenHashMap<>();

    private Bleeding() {}

    static void onHit(LivingEntity victim, BloodType type, float damage, boolean fatal) {
        var wound = WOUNDS.computeIfAbsent(victim.getId(), id -> new Wound(type));
        wound.type = type;
        wound.ticksLeft = Math.min(400, wound.ticksLeft + (int) (damage * 12.0F));
        wound.rate = Math.min(0.6F, Math.max(wound.rate, 0.08F + damage * 0.03F));
    }

    static void tick(ClientLevel level) {
        if (!BloodConfig.bleeding) {
            WOUNDS.clear();
            return;
        }

        if (level.getGameTime() % 20 == 0 && !BloodClient.deferToOther()) {
            findLowHealth(level);
        }

        var iterator = WOUNDS.int2ObjectEntrySet().fastIterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();
            var wound = entry.getValue();

            if (!(level.getEntity(entry.getIntKey()) instanceof LivingEntity entity) || !entity.isAlive() || wound.ticksLeft <= 0) {
                iterator.remove();
                continue;
            }

            wound.ticksLeft--;

            if (RANDOM.nextFloat() < wound.rate * Math.min(1.0F, wound.ticksLeft / 60.0F + 0.2F)) {
                var box = entity.getBoundingBox();
                double x;
                double y;
                double z;

                if (wound.arrows > 0) {
                    // From one of its arrows: a spot fixed on the body, turning with it.
                    var spot = Mth.murmurHash3Mixer(entity.getId() * 31 + RANDOM.nextInt(Math.min(wound.arrows, 8)));
                    var angle = (spot & 0xFFFF) / 65535.0F * Mth.TWO_PI + entity.yBodyRot * Mth.DEG_TO_RAD;
                    var reach = entity.getBbWidth() * 0.45F;
                    x = entity.getX() + Mth.cos(angle) * reach;
                    y = box.minY + (0.35 + (spot >>> 16 & 0xFF) / 255.0 * 0.5) * (box.maxY - box.minY);
                    z = entity.getZ() + Mth.sin(angle) * reach;
                } else {
                    x = box.minX + RANDOM.nextDouble() * (box.maxX - box.minX);
                    y = box.minY + (0.2 + RANDOM.nextDouble() * 0.5) * (box.maxY - box.minY);
                    z = box.minZ + RANDOM.nextDouble() * (box.maxZ - box.minZ);
                }

                var motion = entity.getDeltaMovement();
                BloodClient.emit(
                    level,
                    new net.minecraft.world.phys.Vec3(x, y, z),
                    new net.minecraft.world.phys.Vec3(motion.x * 0.5, -0.02, motion.z * 0.5),
                    wound.type,
                    1.0F + RANDOM.nextFloat() * 1.5F,
                    true
                );
            }
        }
    }

    /** Badly hurt mobs near the player, and ones with arrows in them, keep a slow bleed going. */
    private static void findLowHealth(ClientLevel level) {
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();

        for (var entity : level.entitiesForRendering()) {
            if (!(entity instanceof LivingEntity living) || !living.isAlive() || entity.distanceToSqr(camera) > LOW_RANGE * LOW_RANGE) {
                continue;
            }

            var arrows = living.getArrowCount();
            var known = WOUNDS.get(living.getId());

            if (known != null) {
                known.arrows = arrows;
            }

            if (arrows <= 0 && living.getHealth() / Math.max(1.0F, living.getMaxHealth()) >= LOW_HEALTH) {
                continue;
            }

            var type = BloodTypeRegistry.CLIENT.of(living);

            if (!type.bleeds()) {
                continue;
            }

            var wound = WOUNDS.computeIfAbsent(living.getId(), id -> new Wound(type));
            wound.arrows = arrows;
            wound.ticksLeft = Math.max(wound.ticksLeft, 40);
            wound.rate = Math.max(wound.rate, arrows > 0 ? 0.04F + 0.02F * Math.min(arrows, 5) : 0.05F);
        }
    }

    static void clear() {
        WOUNDS.clear();
    }
}
