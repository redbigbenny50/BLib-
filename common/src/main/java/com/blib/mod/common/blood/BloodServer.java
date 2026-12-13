package com.blib.mod.common.blood;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.WeakHashMap;

import com.blib.api.common.blood.v1.BloodType;
import com.blib.api.common.blood.v1.BloodTypeRegistry;
import com.blib.mod.BLib;
import com.blib.mod.common.network.packet.S2CBloodHitPayload;
import com.blib.mod.common.network.packet.S2CBloodRecordsPayload;
import com.blib.mod.common.network.packet.S2CBloodTypesSyncPayload;
import com.blib.mod.common.network.packet.S2CBloodWeaponPayload;
import com.blib.mod.common.registry.init.BLibGameRules;

/**
 * Server side of advanced blood: with the {@code advancedBlood} game rule on, each bleeding hurt sends one small packet
 * to viewers, and a note is kept in {@link BloodStore} for players who arrive later. The server traces nothing; while
 * nothing bleeds it only tracks player positions once a second.
 */
public final class BloodServer {

    /** Hits weaker than this make no blood (a scratch). */
    private static final float MIN_DAMAGE = 0.5F;

    /**
     * Damage types that always tear a body apart when they kill it, on top of explosions. A data pack can add its own
     * heavy weapons: {@code data/blib/tags/damage_type/blood_chunks.json}.
     */
    public static final TagKey<DamageType> CHUNKS = TagKey.create(
        Registries.DAMAGE_TYPE,
        ResourceLocation.fromNamespaceAndPath(BLib.MOD_ID, "blood_chunks")
    );

    /**
     * A single blow this hard that kills also tears the body apart. It must also be most of the victim's health, so the
     * last bullet into a queen does not burst her.
     */
    private static final float HEAVY_DAMAGE = 18.0F;

    private static final float HEAVY_HEALTH_SHARE = 0.75F;

    /**
     * Notes are handed out for chunks this near a player. Inside it a player is close enough to be sent hits as they
     * happen, so only chunks newly within it need their notes sent. Kept inside the server's view distance, because
     * that is as far as a player is sent anything about a mob.
     */
    private static final int SYNC_RADIUS = 4;

    /**
     * Notes one player is sent at a time at most - the newest. More than a player's own game keeps as stains anyway,
     * and it bounds what joining beside a battlefield costs the network (about 150 kB).
     */
    private static final int SYNC_MAX = 1500;

    /** Notes in one packet at most. */
    private static final int BATCH = 200;

    /** Blood stays on a weapon this long (the client's default). */
    private static final long WEAPON_TICKS = 6000L;

    /** A wounded mob drops a trail mark each time it has moved this far. */
    private static final double TRAIL_STEP = 1.5;

    private static final float LOW_HEALTH = 0.35F;

    /** Where a player was when their surroundings were last looked at. */
    private static final class Scan {

        ResourceKey<Level> dimension;

        int chunkX;

        int chunkZ;

        boolean valid;

        /**
         * Nothing is sent before this (two seconds after the first scan), so a joining player has the blood types
         * first.
         */
        long readyAt;

        boolean sentOwnWeapons;
    }

    private static final WeakHashMap<ServerPlayer, Scan> SCANS = new WeakHashMap<>();

    private static boolean lastSentRule;

    private static int lastSentVersion = -1;

    private BloodServer() {}

    /**
     * The entity whose strike is running inside {@link #strikeWith}, and the hand it struck with. Server thread only.
     */
    private static @Nullable LivingEntity striker;

    private static net.minecraft.world.InteractionHand strikerHand = net.minecraft.world.InteractionHand.MAIN_HAND;

    /**
     * Runs a strike with a hand vanilla would not assume. The swing animation can only start after the hurt, and a
     * player's main-hand swing packet arrives after the attack, so the swing state cannot tell which hand hit.
     */
    public static boolean strikeWith(
        LivingEntity attacker,
        net.minecraft.world.InteractionHand hand,
        java.util.function.BooleanSupplier strike
    ) {
        var outerStriker = striker;
        var outerHand = strikerHand;
        striker = attacker;
        strikerHand = hand;

        try {
            return strike.getAsBoolean();
        } finally {
            striker = outerStriker;
            strikerHand = outerHand;
        }
    }

    /**
     * The hand that struck: the one named through {@link #strikeWith}; otherwise the main hand for a player (a vanilla
     * player attack is always the main hand, and its swing state may still be from an earlier swing); otherwise the
     * hand the mob is swinging.
     */
    private static net.minecraft.world.InteractionHand strikingHand(LivingEntity attacker) {
        if (attacker == striker) {
            return strikerHand;
        }

        if (attacker instanceof net.minecraft.world.entity.player.Player) {
            return net.minecraft.world.InteractionHand.MAIN_HAND;
        }

        return attacker.swinging ? attacker.swingingArm : net.minecraft.world.InteractionHand.MAIN_HAND;
    }

    public static boolean isEnabled(MinecraftServer server) {
        return server.getGameRules().getBoolean(BLibGameRules.ADVANCED_BLOOD);
    }

    /**
     * Called after a hurt has gone through.
     *
     * @param taken  how much health it really took
     * @param amount how hard the blow was before armour
     */
    public static void onHurt(LivingEntity victim, DamageSource source, float taken, float amount) {
        if (!(victim.level() instanceof ServerLevel level) || taken < MIN_DAMAGE || !isEnabled(level.getServer())) {
            return;
        }

        var category = DamageCategory.of(source);

        if (category == DamageCategory.NONE) {
            return;
        }

        var type = BloodTypeRegistry.SERVER.of(victim);
        var fatal = victim.isDeadOrDying();
        var chunks = fatal
            && category != DamageCategory.FALL
            && (category == DamageCategory.EXPLOSION
                || source.is(CHUNKS)
                || amount >= HEAVY_DAMAGE && amount >= victim.getMaxHealth() * HEAVY_HEALTH_SHARE);
        // A dry body (bone) never bleeds, but one torn apart still throws its chips.
        var dry = !type.bleeds();

        if (dry && !(chunks && type.color() != BloodType.RED.color())) {
            return;
        }

        var hit = HitResolver.resolve(victim, source);
        var attacker = dry ? null : HitResolver.melee(source, victim);
        var hand = attacker == null ? net.minecraft.world.InteractionHand.MAIN_HAND : strikingHand(attacker);
        var store = dry ? null : BloodStore.of(level);
        var record = new BloodRecord(
            store == null ? 0L : store.nextId(),
            level.getGameTime(),
            type.id(),
            hit.impact().x,
            hit.impact().y,
            hit.impact().z,
            victim.getX(),
            victim.getY(),
            victim.getZ(),
            (float) hit.direction().x,
            (float) hit.direction().y,
            (float) hit.direction().z,
            taken,
            BloodRecord.pack(category, fatal, chunks, BloodRecord.KIND_HIT),
            victim.getRandom().nextInt(),
            victim.getBbWidth()
        );

        if (store != null) {
            store.add(record);

            if (!fatal) {
                var wound = store.wounds.get(victim.getId());

                if (wound == null) {
                    wound = new BloodStore.Wound(type.id());
                    wound.lastX = victim.getX();
                    wound.lastZ = victim.getZ();
                    store.wounds.put(victim.getId(), wound);
                }

                wound.type = type.id();
                wound.ticksLeft = Math.min(400, wound.ticksLeft + (int) (taken * 12.0F));
            }

            if (attacker != null) {
                bloodyWeapon(level, attacker, hand, victim, type, taken);
            }
        }

        BLib.MOD.networking()
            .sendToAllClientsTrackingEntity(
                victim,
                new S2CBloodHitPayload(
                    victim.getId(),
                    attacker == null ? -1 : attacker.getId(),
                    record,
                    hand == net.minecraft.world.InteractionHand.OFF_HAND
                )
            );
    }

    // ------------------------------------------------------------------------------------------------ weapons

    /**
     * The same sum each player's game does for a hit it sees, so the kept amount matches what was on screen. The hand
     * is decided once here and sent with the hit (an off-hand strike with the dual-wield dagger bloodies the off-hand
     * weapon).
     */
    private static void bloodyWeapon(
        ServerLevel level,
        LivingEntity attacker,
        net.minecraft.world.InteractionHand hand,
        LivingEntity victim,
        BloodType type,
        float damage
    ) {
        var offHand = hand == net.minecraft.world.InteractionHand.OFF_HAND;
        var stack = attacker.getItemInHand(hand);

        if (stack.isEmpty()) {
            return;
        }

        var distance = Math.sqrt(attacker.distanceToSqr(victim));
        var range = HitResolver.WEAPON_BLOOD_RANGE;

        if (distance > range) {
            return;
        }

        var share = distance <= HitResolver.FULL_BLOOD_RANGE
            ? 1.0F
            : (float) (1.0 - 0.75 * (distance - HitResolver.FULL_BLOOD_RANGE) / (range - HitResolver.FULL_BLOOD_RANGE));
        var blood = BloodStore.of(level.getServer().overworld())
            .weapon(attacker.getUUID(), BuiltInRegistries.ITEM.getKey(stack.getItem()), offHand, type.id());
        blood.coverage = Math.min(1.0F, blood.coverage + (0.2F + damage * 0.03F) * share);
        blood.born = level.getGameTime();
    }

    /** A player has begun to be sent this entity: tell them about the blood already on its weapon. */
    public static void onStartTracking(Entity tracked, ServerPlayer player) {
        // Called for every mob that comes into a player's view, so it must cost nothing when no weapon is bloody.
        if (!(tracked instanceof LivingEntity living)) {
            return;
        }

        var store = BloodStore.peek(player.server.overworld());

        if (store != null && store.hasWeapons() && isEnabled(player.server)) {
            sendWeapons(living, player);
        }
    }

    private static void sendWeapons(LivingEntity holder, ServerPlayer to) {
        var store = BloodStore.peek(to.server.overworld());

        if (store == null) {
            return;
        }

        var perItem = store.weapons(holder.getUUID());

        if (perItem == null) {
            return;
        }

        var now = holder.level().getGameTime();

        for (var entry : perItem.entrySet()) {
            var blood = entry.getValue();

            if (now - blood.born < WEAPON_TICKS && now >= blood.born) {
                BLib.MOD.networking()
                    .sendToClient(
                        to,
                        new S2CBloodWeaponPayload(
                            holder.getId(),
                            entry.getKey().item(),
                            entry.getKey().offHand(),
                            blood.type,
                            blood.coverage,
                            blood.born
                        )
                    );
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ ticking

    /** Once a second: resend when the rule was flipped or the data packs were reloaded. */
    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 != 0) {
            return;
        }

        var rule = isEnabled(server);
        var version = BloodTypeRegistry.SERVER.version();

        if (rule != lastSentRule || version != lastSentVersion) {
            if (lastSentRule && !rule) {
                // Turned off: every player's game clears its blood, so the kept notes go too.
                for (var level : server.getAllLevels()) {
                    var store = BloodStore.peek(level);

                    if (store != null) {
                        store.clear();
                    }
                }
            }

            lastSentRule = rule;
            lastSentVersion = version;
            BLib.MOD.networking().sendToAllClients(server, snapshot(server));
        }

        if (rule && server.getTickCount() % 200 == 0) {
            pruneWeapons(server);
        }
    }

    /** Every tick, for each dimension. Does nothing until something has bled there. */
    public static void tickLevel(ServerLevel level) {
        var time = level.getGameTime();

        if (time % 10 != 0 || !isEnabled(level.getServer())) {
            return;
        }

        var store = BloodStore.peek(level);

        if (store != null) {
            if (!store.wounds.isEmpty()) {
                trails(level, store, time);
            }

            if (time % 200 == 0) {
                store.prune(level);
            }
        }

        // Where each player is gets noted even while nothing has bled here, so that leaving a dimension and coming
        // back is always seen as arriving afresh.
        if (time % 20 == 0) {
            for (var player : level.players()) {
                scan(level, store, player, time);
            }
        }
    }

    /** Wounded mobs leave a mark each time they have moved on a little, so their trail can be shown again later. */
    private static void trails(ServerLevel level, BloodStore store, long time) {
        var iterator = store.wounds.int2ObjectEntrySet().fastIterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();
            var wound = entry.getValue();

            if (!(level.getEntity(entry.getIntKey()) instanceof LivingEntity entity) || !entity.isAlive()) {
                iterator.remove();
                continue;
            }

            // Badly hurt mobs, and ones with arrows in them, keep bleeding - as they do on every player's screen.
            if (entity.getHealth() < entity.getMaxHealth() * LOW_HEALTH || entity.getArrowCount() > 0) {
                wound.ticksLeft = Math.max(wound.ticksLeft, 40);
            }

            wound.ticksLeft -= 10;

            if (wound.ticksLeft <= 0) {
                iterator.remove();
                continue;
            }

            var dx = entity.getX() - wound.lastX;
            var dz = entity.getZ() - wound.lastZ;

            if (dx * dx + dz * dz < TRAIL_STEP * TRAIL_STEP) {
                continue;
            }

            wound.lastX = entity.getX();
            wound.lastZ = entity.getZ();
            var y = entity.getY() + entity.getBbHeight() * 0.5;
            store.add(
                new BloodRecord(
                    store.nextId(),
                    time,
                    wound.type,
                    entity.getX(),
                    y,
                    entity.getZ(),
                    entity.getX(),
                    entity.getY(),
                    entity.getZ(),
                    0.0F,
                    -1.0F,
                    0.0F,
                    0.0F,
                    BloodRecord.pack(DamageCategory.NONE, false, false, BloodRecord.KIND_DRIP),
                    entity.getRandom().nextInt(),
                    entity.getBbWidth()
                )
            );
        }
    }

    /** Sends a player the notes for the chunks that have just come within reach of them. */
    private static void scan(ServerLevel level, @Nullable BloodStore store, ServerPlayer player, long time) {
        var scan = SCANS.get(player);

        if (scan == null) {
            scan = new Scan();
            scan.readyAt = time + 40;
            SCANS.put(player, scan);
        }

        if (time < scan.readyAt) {
            return;
        }

        // Nobody is "tracking" themselves, so a player's own weapon is told to them here. Again after a portal: the
        // client clears all blood on a new level, and the same player object comes through, so once was not enough.
        if (!scan.sentOwnWeapons || scan.dimension != null && scan.dimension != level.dimension()) {
            scan.sentOwnWeapons = true;
            sendWeapons(player, player);
        }

        var cx = player.chunkPosition().x;
        var cz = player.chunkPosition().z;
        var had = scan.valid && scan.dimension == level.dimension();
        var oldX = scan.chunkX;
        var oldZ = scan.chunkZ;
        scan.valid = true;
        scan.dimension = level.dimension();
        scan.chunkX = cx;
        scan.chunkZ = cz;

        if (store == null || store.isEmpty() || had && oldX == cx && oldZ == cz) {
            return;
        }

        var radius = Math.max(2, Math.min(SYNC_RADIUS, level.getServer().getPlayerList().getViewDistance() - 1));
        var out = new ArrayList<BloodRecord>();
        store.collect(cx, cz, radius, time, (x, z) -> !had || Math.abs(x - oldX) > radius || Math.abs(z - oldZ) > radius, out);

        if (out.size() > SYNC_MAX) {
            out.sort((a, b) -> Long.compare(b.time(), a.time()));
            out.subList(SYNC_MAX, out.size()).clear();
        }

        for (var from = 0; from < out.size(); from += BATCH) {
            BLib.MOD.networking()
                .sendToClient(player, new S2CBloodRecordsPayload(new ArrayList<>(out.subList(from, Math.min(out.size(), from + BATCH)))));
        }
    }

    /** Weapon blood wears off with time, and at once in water - the same as on screen. */
    private static void pruneWeapons(MinecraftServer server) {
        var store = BloodStore.peek(server.overworld());

        if (store == null) {
            return;
        }

        for (var holder : store.pruneWeapons(server.overworld().getGameTime(), WEAPON_TICKS)) {
            for (var level : server.getAllLevels()) {
                var entity = level.getEntity(holder);

                if (entity != null) {
                    if (entity.isInWater() || !entity.isAlive()) {
                        store.forgetWeapons(holder);
                    }

                    break;
                }
            }
        }
    }

    public static void onJoin(ServerPlayer player) {
        BLib.MOD.networking().sendToClient(player, snapshot(player.server));
    }

    public static void onServerStopped() {
        lastSentRule = false;
        lastSentVersion = -1;
        SCANS.clear();
    }

    private static S2CBloodTypesSyncPayload snapshot(MinecraftServer server) {
        return S2CBloodTypesSyncPayload.of(isEnabled(server), BloodTypeRegistry.SERVER.all());
    }
}
