package com.blib.mod.client.blood;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.ArrayList;

import com.blib.api.common.blood.v1.BloodType;
import com.blib.api.common.blood.v1.BloodTypeRegistry;
import com.blib.mod.BLib;
import com.blib.mod.common.blood.BloodRecord;
import com.blib.mod.common.blood.DamageCategory;
import com.blib.mod.common.network.packet.S2CBloodHitPayload;
import com.blib.mod.common.network.packet.S2CBloodRecordsPayload;
import com.blib.mod.common.network.packet.S2CBloodTypesSyncPayload;
import com.blib.mod.common.network.packet.S2CBloodWeaponPayload;
import com.blib.mod.common.registry.init.BLibSoundEvents;

/**
 * The client side of advanced blood: droplets, stains, trails, footprints, weapon blood and the vignette, all drawn
 * from the server's hit packet, and all cleared when the advancedBlood game rule turns off. Missed hits arrive as
 * {@link BloodRecord}s via {@link BloodReplay} and are laid at their real age, so blood matches for everyone. Live and
 * replayed hits share {@link #spray} and {@link #land}.
 */
public final class BloodClient {

    private static final RandomSource RANDOM = RandomSource.create();

    static final StainStore STAINS = new StainStore();

    private static boolean enabled;

    /**
     * The world the stains belong to. Held weakly so the last world (its chunks and entities) is not kept in memory
     * while the player sits in the menus after leaving it.
     */
    private static java.lang.ref.WeakReference<Level> lastLevel = new java.lang.ref.WeakReference<>(null);

    /** Blood clouds in water at once; past this a drop reaching water just goes. */
    private static final int MAX_CLOUDS = 256;

    /** Whether Cruor (the blood mod this is based on) is installed alongside, checked once. */
    private static @Nullable Boolean cruorLoaded;

    /** Whether Hematic (another blood mod) is installed alongside, checked with Cruor. */
    private static boolean hematicLoaded;

    private static long lastSplatSound;

    private static final java.util.Set<Integer> POOLED_OWNERS = new java.util.HashSet<>();

    private BloodClient() {}

    /** Whether the server has advanced blood on. Other mods' own blood (acid pools) goes by this alone. */
    public static boolean isEnabled() {
        return enabled;
    }

    /** Whether blood is drawn for this player: the server has it on and they have not hidden it. */
    public static boolean shows() {
        return enabled && !BloodConfig.hidden;
    }

    /**
     * The hide-blood key: turns all blood off, or back on, for this player only. Nothing is thrown away: what bleeds
     * while it is hidden waits and is shown when blood comes back.
     */
    public static void toggleHidden() {
        BloodConfig.ensureLoaded();
        BloodConfig.hidden = !BloodConfig.hidden;
        BloodConfig.save();
        var player = Minecraft.getInstance().player;

        if (player != null) {
            player.displayClientMessage(
                net.minecraft.network.chat.Component.literal(BloodConfig.hidden ? "Blood hidden" : "Blood shown"),
                true
            );
        }
    }

    /** Where a drop thrown by a hit goes: into the air as a particle, or straight to where it lands. */
    @FunctionalInterface
    private interface DropSink {

        void drop(Vec3 origin, Vec3 velocity, float texels, boolean drip);
    }

    /**
     * True when Cruor or Hematic is installed and this player's config leaves hit blood to it, so hits don't bleed
     * twice. Only BLib's hit effects stop; pools other mods place on purpose (avp_alien's acid) still show.
     */
    public static boolean deferToOther() {
        if (cruorLoaded == null) {
            cruorLoaded = com.blib.api.BLibAPI.isModLoaded("cruor");
            hematicLoaded = com.blib.api.BLibAPI.isModLoaded("hematic");
            BloodConfig.ensureLoaded();

            if (cruorLoaded) {
                BLib.LOGGER.info(
                    "[BLib] Cruor is installed: {}",
                    BloodConfig.deferToCruor
                        ? "BLib leaves hit blood to it (set defer_to_cruor to false in blib-blood.json to use BLib's instead)"
                        : "defer_to_cruor is off, so both draw blood on every hit"
                );
            }

            if (hematicLoaded) {
                BLib.LOGGER.info(
                    "[BLib] Hematic is installed: {}",
                    BloodConfig.deferToHematic
                        ? "BLib leaves hit blood to it (set defer_to_hematic to false in blib-blood.json to use BLib's instead)"
                        : "defer_to_hematic is off, so both draw blood on every hit"
                );
            }
        }

        return cruorLoaded && BloodConfig.deferToCruor || hematicLoaded && BloodConfig.deferToHematic;
    }

    /**
     * While hit blood is left to another mod, whether a torn-apart body's chunks are still BLib's to throw: yes when
     * that mod has none of its own (Cruor), no when it has (Hematic).
     */
    private static boolean chunksWhileDeferring() {
        return BloodConfig.chunks && !(hematicLoaded && BloodConfig.deferToHematic);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Packets
    // ------------------------------------------------------------------------------------------------------------

    public static void onTypes(S2CBloodTypesSyncPayload payload) {
        var types = new ArrayList<BloodType>(payload.types().size());

        for (var entry : payload.types()) {
            types.add(entry.toType());
        }

        BloodTypeRegistry.CLIENT.replace(types);
        var was = enabled;
        enabled = payload.enabled();

        if (was && !enabled) {
            clearAll();
        }
    }

    private static net.minecraft.world.InteractionHand handOf(S2CBloodHitPayload hit) {
        return hit.offHand() ? net.minecraft.world.InteractionHand.OFF_HAND : net.minecraft.world.InteractionHand.MAIN_HAND;
    }

    public static void onHit(S2CBloodHitPayload hit) {
        var level = Minecraft.getInstance().level;

        if (!enabled || level == null) {
            return;
        }

        syncLevel(level);

        BloodConfig.ensureLoaded();

        var record = hit.record();

        if (deferToOther()) {
            // The other mod draws this hit. Only the chunks may still be ours, and then they leave no stain.
            if (record.chunks() && !BloodConfig.hidden && chunksWhileDeferring()) {
                var chunkType = BloodTypeRegistry.CLIENT.byId(record.type());

                if (chunkType != null) {
                    chunks(level, record, chunkType, true, level.getGameTime(), false);
                }
            }

            return;
        }

        if (BloodConfig.hidden) {
            // Kept for when blood is shown again: the stains through the replay, and the weapon's blood on the weapon
            // (only drawn while blood shows). Trails and the screen flash are of the moment and are skipped.
            BloodReplay.offer(record);

            var hiddenType = BloodTypeRegistry.CLIENT.byId(record.type());

            if (
                hiddenType != null
                    && hiddenType.bleeds()
                    && hit.attacker() >= 0
                    && BloodConfig.weaponBlood
                    && level.getEntity(hit.victim()) instanceof LivingEntity hiddenVictim
                    && level.getEntity(hit.attacker()) instanceof LivingEntity hiddenAttacker
            ) {
                WeaponBlood.onHit(hiddenAttacker, handOf(hit), hiddenVictim, hiddenType, record.damage());
            }

            return;
        }

        if (!BloodReplay.firstSight(record)) {
            return;
        }

        var type = BloodTypeRegistry.CLIENT.byId(record.type());

        if (type == null) {
            return;
        }

        apply(level, record, type, true);

        if (!type.bleeds()) {
            return;
        }

        var victim = level.getEntity(hit.victim()) instanceof LivingEntity living ? living : null;

        if (victim != null && BloodConfig.bleeding) {
            Bleeding.onHit(victim, type, record.damage(), record.fatal());
        }

        if (
            victim != null
                && hit.attacker() >= 0
                && BloodConfig.weaponBlood
                && level.getEntity(hit.attacker()) instanceof LivingEntity attacker
        ) {
            WeaponBlood.onHit(attacker, handOf(hit), victim, type, record.damage());
        }

        if (victim != null && victim == Minecraft.getInstance().player) {
            BloodVignette.onHurt(record.damage() / Math.max(1.0F, victim.getMaxHealth()));
        }
    }

    /** Blood spilled near here that this player was not there to see. */
    public static void onRecords(S2CBloodRecordsPayload payload) {
        if (!enabled || Minecraft.getInstance().level == null) {
            return;
        }

        syncLevel(Minecraft.getInstance().level);

        BloodConfig.ensureLoaded();

        if (deferToOther()) {
            return;
        }

        // Nearest first, so the blood around the player is the first to be laid down.
        var records = new ArrayList<>(payload.records());
        var eye = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        records.sort(java.util.Comparator.comparingDouble(record -> eye.distanceToSqr(record.x(), record.y(), record.z())));
        BloodReplay.offer(records);
    }

    /** The blood already on a holder's weapon, as the server kept it. */
    public static void onWeapon(S2CBloodWeaponPayload payload) {
        var level = Minecraft.getInstance().level;

        if (!enabled || level == null) {
            return;
        }

        syncLevel(level);

        BloodConfig.ensureLoaded();
        var type = BloodTypeRegistry.CLIENT.byId(payload.bloodType());

        if (type != null && BloodConfig.weaponBlood && !deferToOther()) {
            WeaponBlood.onSync(
                payload.holder(),
                payload.item(),
                payload.offHand(),
                type,
                payload.coverage(),
                payload.born(),
                level.getGameTime()
            );
        }
    }

    /** Lays down, all at once, the blood of something that happened while this player was away. */
    static void replay(ClientLevel level, BloodRecord record) {
        var type = BloodTypeRegistry.CLIENT.byId(record.type());

        if (type != null && type.bleeds()) {
            apply(level, record, type, false);
        }
    }

    /**
     * Everything one record draws on the world: the spray, the pool under a body, the chunks of one torn apart.
     *
     * @param live true for a hit happening now (drops fly, sounds play); false for one being shown after the fact
     */
    private static void apply(ClientLevel level, BloodRecord record, BloodType type, boolean live) {
        var time = live ? level.getGameTime() : record.time();
        var random = RandomSource.create(record.seed());
        DropSink sink = live
            ? (origin, velocity, texels, drip) -> emit(level, origin, velocity, type, texels, drip)
            : (origin, velocity, texels, drip) -> BloodTrace.land(level, origin, velocity, type, texels, drip, time);

        if (record.kind() == BloodRecord.KIND_DRIP) {
            // A trail drop from a badly wounded mob; Bleeding Trails off hides them, stored ones included.
            if (!BloodConfig.bleeding) {
                return;
            }
            sink.drop(new Vec3(record.x(), record.y(), record.z()), new Vec3(0, -0.02, 0), 1.0F + random.nextFloat() * 1.5F, true);
            return;
        }

        if (type.bleeds()) {
            spray(
                new Vec3(record.x(), record.y(), record.z()),
                new Vec3(record.dirX(), record.dirY(), record.dirZ()),
                record.width(),
                record.damage(),
                record.category(),
                type,
                random,
                sink
            );

            if (record.fatal() && BloodConfig.deathPools && type.flows()) {
                var size = Mth.clamp(record.width() * 0.6F, 0.25F, 1.0F);
                placePool(level, record.vx(), record.vy(), record.vz(), type, 0.05F, size, 160, -1, time);
            }
        }

        if (record.chunks()) {
            chunks(level, record, type, live, time, true);
        }
    }

    /**
     * A body killed by an explosion or a very heavy blow throws a few chunks. Their own random run, so switching chunks
     * off changes nothing about the spray.
     *
     * @param marks false when another blood mod is drawing this hit's blood: the chunks then leave no stain of ours
     */
    private static void chunks(ClientLevel level, BloodRecord record, BloodType type, boolean live, long time, boolean marks) {
        if (!BloodConfig.chunks) {
            return;
        }

        var random = RandomSource.create(record.seed() ^ 0x5DEECE66DL);
        var count = Mth.clamp(2 + (int) (record.width() * 4.0F), 3, 10);
        var origin = new Vec3(record.vx(), record.vy() + Math.max(0.4, record.width() * 0.8), record.vz());

        for (var i = 0; i < count; i++) {
            var velocity = randomDirection(random).scale(0.16 + random.nextFloat() * 0.3).add(0, 0.18 + random.nextFloat() * 0.2, 0);
            var texels = 1.5F + random.nextFloat() * 2.0F;
            var at = origin.add(jitter(random, record.width() * 0.5));

            if (live) {
                if (BloodChunkParticle.live < BloodChunkParticle.MAX_LIVE) {
                    Minecraft.getInstance().particleEngine.add(
                        new BloodChunkParticle(level, at.x, at.y, at.z, velocity.x, velocity.y, velocity.z, type, texels, marks)
                    );
                }
            } else if (marks && type.bleeds()) {
                // The chunk itself is long gone; the splat it left is not.
                BloodTrace.land(level, at, velocity, type, 4.0F, false, time);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Spray
    // ------------------------------------------------------------------------------------------------------------

    private static void spray(
        Vec3 impact,
        Vec3 direction,
        float width,
        float damage,
        DamageCategory category,
        BloodType type,
        RandomSource random,
        DropSink sink
    ) {
        var scale = type.amount() * BloodConfig.amount;
        var count = (int) Mth.clamp((2.0F + damage * 1.6F) * scale, 1.0F, 40.0F);

        if (category == DamageCategory.EXPLOSION) {
            count = (int) Math.min(60, count * 1.5F);
        } else if (category == DamageCategory.FALL) {
            count = Math.max(1, count / 2);
        }

        var exit = impact.add(direction.scale(width));

        for (var i = 0; i < count; i++) {
            Vec3 origin = impact;
            Vec3 velocity;

            switch (category) {
                case SHARP -> velocity = cone(direction, 0.6F, random).scale(0.12 + random.nextFloat() * 0.25).add(0, 0.08, 0);
                case PIERCE -> {
                    // Most out of the far side along the shot, the rest back towards the shooter.
                    if (random.nextFloat() < 0.7F) {
                        origin = exit;
                        velocity = cone(direction, 0.35F, random).scale(0.18 + random.nextFloat() * 0.3);
                    } else {
                        velocity = cone(direction.reverse(), 0.6F, random).scale(0.06 + random.nextFloat() * 0.12);
                    }
                }
                case EXPLOSION -> velocity = randomDirection(random).scale(0.15 + random.nextFloat() * 0.35).add(0, 0.1, 0);
                case FALL -> {
                    var angle = random.nextFloat() * Mth.TWO_PI;
                    var speed = 0.04 + random.nextFloat() * 0.1;
                    velocity = new Vec3(Mth.cos(angle) * speed, 0.05 + random.nextFloat() * 0.05, Mth.sin(angle) * speed);
                }
                default -> velocity = cone(direction.reverse(), 1.0F, random).scale(0.06 + random.nextFloat() * 0.16).add(0, 0.06, 0);
            }

            var roll = random.nextFloat();
            var texels = roll < 0.6F
                ? 1.0F + random.nextFloat()
                : roll < 0.9F ? 2.0F + random.nextFloat() : 3.0F + random.nextFloat() * 2.0F;
            sink.drop(origin.add(jitter(random, 0.05)), velocity, texels, false);
        }

        // Big hits throw a few heavy gouts that land as large splats.
        if (damage >= 6.0F && category != DamageCategory.FALL) {
            var gouts = 1 + random.nextInt(Math.min(4, (int) (damage / 5.0F)) + 1);

            for (var i = 0; i < gouts; i++) {
                var base = category == DamageCategory.PIERCE ? direction : direction.reverse();
                sink.drop(
                    impact,
                    cone(base, 0.5F, random).scale(0.1 + random.nextFloat() * 0.15).add(0, 0.1, 0),
                    6.0F + random.nextFloat() * 3.0F,
                    false
                );
            }
        }
    }

    static void emit(ClientLevel level, Vec3 at, Vec3 velocity, BloodType type, float texels, boolean drip) {
        // Hide Blood: stains keep ageing while hidden, but no drop falls from them (it would splat and leave a new
        // stain).
        if (BloodConfig.hidden || BloodDropParticle.live >= BloodConfig.maxDroplets) {
            return;
        }

        Minecraft.getInstance().particleEngine.add(
            new BloodDropParticle(level, at.x, at.y, at.z, velocity.x, velocity.y, velocity.z, type, texels, drip)
        );
    }

    /** A drop let go from a ceiling, a wound or a weapon. */
    static void drip(ClientLevel level, double x, double y, double z, BloodType type) {
        emit(level, new Vec3(x, y, z), new Vec3(0, -0.02, 0), type, 1.5F + RANDOM.nextFloat(), true);
    }

    static void cloud(ClientLevel level, double x, double y, double z, BloodType type, float texels) {
        if (BloodCloudParticle.live >= MAX_CLOUDS) {
            return;
        }

        Minecraft.getInstance().particleEngine.add(new BloodCloudParticle(level, x, y, z, type, texels));
    }

    static void sizzle(ClientLevel level, double x, double y, double z) {
        level.addParticle(ParticleTypes.SMOKE, x, y + 0.1, z, 0.0, 0.03, 0.0);
        play(level, x, y, z, SoundEvents.LAVA_EXTINGUISH, 0.15F, 1.6F);
    }

    private static Vec3 cone(Vec3 axis, float spread, RandomSource random) {
        return axis.add(randomDirection(random).scale(spread)).normalize();
    }

    private static Vec3 randomDirection(RandomSource random) {
        var z = random.nextFloat() * 2.0F - 1.0F;
        var angle = random.nextFloat() * Mth.TWO_PI;
        var r = Mth.sqrt(1.0F - z * z);
        return new Vec3(r * Mth.cos(angle), z, r * Mth.sin(angle));
    }

    private static Vec3 jitter(RandomSource random, double size) {
        return new Vec3((random.nextDouble() - 0.5) * size, (random.nextDouble() - 0.5) * size, (random.nextDouble() - 0.5) * size);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Landing
    // ------------------------------------------------------------------------------------------------------------

    /**
     * A drop struck a block face: leave the right stain.
     *
     * @param now    when it struck: the present for a drop seen flying, the past for blood shown after the fact
     * @param replay true when shown after the fact: no sound and no smoke, the moment is long gone
     */
    static void land(
        ClientLevel level,
        double x,
        double y,
        double z,
        Direction face,
        double vx,
        double vy,
        double vz,
        BloodType type,
        float texels,
        boolean drip,
        long now,
        boolean replay
    ) {
        var contact = contact(level, x, y, z, face);

        if (contact == null) {
            return;
        }

        if (!replay) {
            playLanding(level, contact, type, texels, drip, now);
        }

        if (!replay && type.acid() && RANDOM.nextInt(3) == 0) {
            level.addParticle(ParticleTypes.SMOKE, contact.x, contact.y + 0.05, contact.z, 0.0, 0.02, 0.0);
        }

        // On a floor, drops gather: into an existing pool, or enough of them into a new one.
        if (face == Direction.UP && BloodConfig.pools && type.flows()) {
            var pool = STAINS.near(face, contact.x, contact.y, contact.z, 0.1, true, now);

            if (pool != null) {
                pool.spread(Math.min(1.0F, pool.level(now) + 0.04F + texels * 0.01F), 30, now);
                STAINS.markDirty(pool);
                return;
            }

            var spot = STAINS.near(face, contact.x, contact.y, contact.z, 0.15, false, now);

            if (spot != null && spot.kind == Stain.SPLAT && spot.type == type && ++spot.hits >= 6) {
                placePool(level, spot.x, spot.y, spot.z, type, 0.1F, 0.35F, 80, -1, now);
                return;
            }
        }

        // How it struck: straight on leaves a round splat, glancing a streak along its path.
        var normal = Vec3.atLowerCornerOf(face.getNormal());
        var velocity = new Vec3(vx, vy, vz);
        var along = velocity.dot(normal);
        var planar = velocity.subtract(normal.scale(along));
        var stretched = texels >= 2.0F && planar.length() > Math.abs(along) * 1.2;
        Stain stain;

        if (stretched) {
            stain = streak(contact, face, planar, type, texels, now);
        } else {
            var sprite = BloodSprites.nearest(texels >= 3.0F ? "splat" : "drop", texels * 1.6F, RANDOM);

            if (sprite == null) {
                return;
            }

            var angle = RANDOM.nextInt(4) * Mth.HALF_PI;
            stain = new Stain(
                face,
                contact.x,
                contact.y,
                contact.z,
                angle,
                sprite.w() / 32.0F,
                sprite.h() / 32.0F,
                sprite,
                type,
                Stain.SPLAT,
                now,
                0.95F
            );
        }

        if (stain == null) {
            return;
        }

        STAINS.add(stain);

        // Wet blood on a wall runs down it: a mid-sized drop often, a heavy one nearly always, but not on top of a
        // run already there, so a burst on one spot does not stack a dozen of them.
        if (face.getAxis().isHorizontal() && type.flows() && BloodConfig.runs && texels >= 2.0F) {
            var chance = texels >= 3.0F ? 0.85F : 0.4F;

            if (RANDOM.nextFloat() < chance && !hasRunAt(face, contact, now)) {
                run(contact, face, type, now);
            }
        }
    }

    private static @Nullable Stain streak(Vec3 contact, Direction face, Vec3 planar, BloodType type, float texels, long now) {
        var axis = face.getAxis();
        var ps = axis == Direction.Axis.X ? planar.z : planar.x;
        var pt = axis == Direction.Axis.Y ? planar.z : planar.y;
        var heading = Math.atan2(pt, ps);
        // Kept on the pixel grid: straight streaks every 90 degrees, the diagonal sprites in between.
        var eighth = (int) Math.round(heading / (Math.PI / 4.0));
        var diagonal = (eighth & 1) != 0;
        var sprite = BloodSprites.nearest(diagonal ? "streak_diag" : "streak", texels * 1.2F, RANDOM);

        if (sprite == null) {
            return null;
        }

        var angle = (float) (eighth * Math.PI / 4.0 + (diagonal ? Math.PI / 4.0 : 0.0));
        return new Stain(
            face,
            contact.x,
            contact.y,
            contact.z,
            angle,
            sprite.w() / 32.0F,
            sprite.h() / 32.0F,
            sprite,
            type,
            Stain.SPLAT,
            now,
            0.95F
        );
    }

    /** {@return whether a run already hangs from about here} One near look-up in this stain's section. */
    private static boolean hasRunAt(Direction face, Vec3 contact, long now) {
        return STAINS.hasRunFrom(face, contact.x, contact.y, contact.z, 0.15);
    }

    private static void run(Vec3 contact, Direction face, BloodType type, long now) {
        var sprite = BloodSprites.random("run", RANDOM);

        if (sprite == null) {
            return;
        }

        // Hang the sprite from its anchor at the point of impact; with no turn its v runs down the wall.
        var dv = (sprite.ay() - sprite.h() / 2.0F) / 16.0F;
        var du = (sprite.ax() - sprite.w() / 2.0F) / 16.0F;
        // U = (1, 0) and V = (0, -1) in (s, t): the centre sits below the anchor.
        var centreS = -du;
        var centreT = dv;
        var x = contact.x;
        var y = contact.y + centreT;
        var z = contact.z;

        if (face.getAxis() == Direction.Axis.X) {
            z += centreS;
        } else {
            x += centreS;
        }

        var stain = new Stain(face, x, y, z, 0.0F, sprite.w() / 32.0F, sprite.h() / 32.0F, sprite, type, Stain.RUN, now, 0.9F);
        stain.spread(1.0F, -(40 + RANDOM.nextInt(60)), now);
        STAINS.add(stain);
    }

    /**
     * Lays a pool on the floor at or just below (x, y, z). Pools are drawn at the sprite's own size, so their texels
     * match the blocks'; how far one has spread is its level (0..1, about 1.1 blocks out at 1), growing from
     * {@code from} to {@code to} over {@code ticks}.
     */
    static void placePool(
        ClientLevel level,
        double x,
        double y,
        double z,
        BloodType type,
        float from,
        float to,
        int ticks,
        int owner,
        long now
    ) {
        var floor = floorBelow(level, x, y, z);

        if (floor == null) {
            return;
        }

        var sprite = BloodSprites.random("pool", RANDOM);

        if (sprite == null) {
            return;
        }

        var angle = RANDOM.nextInt(4) * Mth.HALF_PI;
        var stain = new Stain(
            Direction.UP,
            x,
            floor,
            z,
            angle,
            sprite.w() / 32.0F,
            sprite.h() / 32.0F,
            sprite,
            type,
            Stain.POOL,
            now,
            0.95F
        );
        stain.levelFrom = from;
        stain.levelTo = from;
        stain.spread(to, ticks, now);
        stain.owner = owner;
        STAINS.add(stain);
    }

    private static @Nullable Double floorBelow(ClientLevel level, double x, double y, double z) {
        var pos = BlockPos.containing(x, y + 0.2, z).mutable();

        for (var i = 0; i < 3; i++, pos.move(Direction.DOWN)) {
            var shape = level.getBlockState(pos).getCollisionShape(level, pos);

            if (!shape.isEmpty()) {
                var top = pos.getY() + shape.max(Direction.Axis.Y);

                if (top <= y + 0.25) {
                    return top;
                }
            }
        }

        return null;
    }

    /** The point on the struck face, with its plane snapped to the block's real surface. */
    private static @Nullable Vec3 contact(ClientLevel level, double x, double y, double z, Direction face) {
        var cx = x;
        var cy = y;
        var cz = z;

        switch (face) {
            case DOWN -> cy += 0.02;
            case EAST -> cx -= 0.01;
            case WEST -> cx += 0.01;
            case SOUTH -> cz -= 0.01;
            case NORTH -> cz += 0.01;
            default -> {}
        }

        var step = face.getNormal();
        var support = BlockPos.containing(cx - step.getX() * 0.01, cy - step.getY() * 0.01, cz - step.getZ() * 0.01);
        var shape = level.getBlockState(support).getCollisionShape(level, support);

        if (shape.isEmpty()) {
            return null;
        }

        var axis = face.getAxis();
        var positive = face.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        var plane = support.get(axis) + (positive ? shape.max(axis) : shape.min(axis));

        switch (axis) {
            case X -> {
                if (Math.abs(plane - cx) < 0.1) {
                    cx = plane;
                }
            }
            case Y -> {
                if (Math.abs(plane - cy) < 0.1) {
                    cy = plane;
                }
            }
            case Z -> {
                if (Math.abs(plane - cz) < 0.1) {
                    cz = plane;
                }
            }
        }

        return new Vec3(cx, cy, cz);
    }

    private static void playLanding(ClientLevel level, Vec3 at, BloodType type, float texels, boolean drip, long now) {
        if (!BloodConfig.sounds || now - lastSplatSound < 2) {
            return;
        }

        if (drip) {
            lastSplatSound = now;
            play(level, at.x, at.y, at.z, BLibSoundEvents.BLOOD_DRIP.get(), 0.35F, 0.9F + RANDOM.nextFloat() * 0.3F);
        } else if (texels >= 2.0F || RANDOM.nextInt(3) == 0) {
            lastSplatSound = now;
            play(level, at.x, at.y, at.z, BLibSoundEvents.BLOOD_SPLAT.get(), 0.25F + texels * 0.05F, 0.85F + RANDOM.nextFloat() * 0.3F);
        }

        if (type.acid() && RANDOM.nextInt(4) == 0) {
            play(level, at.x, at.y, at.z, SoundEvents.LAVA_EXTINGUISH, 0.08F, 1.8F + RANDOM.nextFloat() * 0.2F);
        }
    }

    static void play(ClientLevel level, double x, double y, double z, SoundEvent sound, float volume, float pitch) {
        if (!BloodConfig.sounds || BloodConfig.volume <= 0.0F) {
            return;
        }

        level.playLocalSound(x, y, z, sound, SoundSource.NEUTRAL, volume * BloodConfig.volume, pitch, false);
    }

    // ------------------------------------------------------------------------------------------------------------
    // API for other mods
    // ------------------------------------------------------------------------------------------------------------

    /**
     * A pool that belongs to an entity (an acid puddle under avp_alien's acid), spreading under it and fading once it
     * is gone. Each entity gets one. {@code radius} in blocks.
     */
    public static void poolUnder(Entity owner, BloodType type, float radius) {
        if (!enabled || !(owner.level() instanceof ClientLevel level) || !POOLED_OWNERS.add(owner.getId())) {
            return;
        }

        BloodConfig.ensureLoaded();
        placePool(
            level,
            owner.getX(),
            owner.getY(),
            owner.getZ(),
            type,
            0.05F,
            Mth.clamp(radius / 1.1F, 0.1F, 1.0F),
            30,
            owner.getId(),
            level.getGameTime()
        );
    }

    // ------------------------------------------------------------------------------------------------------------
    // Ticking and drawing
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Clears everything when the world changed (a portal trip, a relog). Checked when a blood packet arrives as well as
     * each tick: the server sends the blood near a new arrival straight away, and that can be handled before the first
     * tick in the new world, which would otherwise clear it again.
     */
    private static void syncLevel(Level level) {
        if (lastLevel.get() != level) {
            lastLevel = new java.lang.ref.WeakReference<>(level);
            clearAll();
            // The GOAP and pathfinding debug overlays have no level hook of their own; this runs every client tick
            // and notices the new level first, so they are cleared here too or they showed the last world's data.
            com.blib.mod.client.render.debug.PathfindingDebugState.INSTANCE.clear();
            com.blib.mod.client.render.goap.GOAPDebugState.INSTANCE.clear();
        }
    }

    public static void tick(Level level) {
        if (!(level instanceof ClientLevel clientLevel) || Minecraft.getInstance().level != clientLevel) {
            return;
        }

        syncLevel(level);

        if (!enabled) {
            return;
        }

        BloodConfig.ensureLoaded();
        BloodDropParticle.recount();
        BloodCloudParticle.recount();
        BloodChunkParticle.recount();
        // Stains go on ageing while blood is hidden, so what comes back is as old as it should be.
        STAINS.tick(clientLevel);
        BloodReplay.tick(clientLevel);
        WeaponBlood.tick(clientLevel);

        if (!BloodConfig.hidden) {
            Bleeding.tick(clientLevel);
            Footprints.tick(clientLevel);
            BloodVignette.tick();
        }

        if (clientLevel.getGameTime() % 200 == 0) {
            POOLED_OWNERS.removeIf(id -> clientLevel.getEntity(id) == null);
        }
    }

    /**
     * From the level renderer: once after the world's solid things ({@code early}, where only the shader-pack path
     * draws) and once just before translucent terrain.
     */
    public static void render(Matrix4f view, Matrix4f projection, float partialTick, boolean early) {
        var level = Minecraft.getInstance().level;

        if (!enabled || level == null) {
            return;
        }

        STAINS.render(level, view, projection, partialTick, early);
    }

    static int dryTicks(BloodType type) {
        return (type.drySeconds() > 0 ? type.drySeconds() : BloodConfig.drySeconds) * 20;
    }

    private static void clearAll() {
        // Game time starts over in another world: a throttle left at the old world's time would mute every splat.
        lastSplatSound = 0;
        STAINS.clear();
        BloodReplay.clear();
        Bleeding.clear();
        Footprints.clear();
        WeaponBlood.clear();
        BloodVignette.clear();
        POOLED_OWNERS.clear();
        DamageLookTextures.clear();
    }
}
