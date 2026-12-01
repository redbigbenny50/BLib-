package com.blib.mod.common.blood;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

import com.blib.api.common.blood.v1.BloodTypeRegistry;
import com.blib.mod.BLib;
import com.blib.mod.common.network.packet.S2CBloodHitPayload;
import com.blib.mod.common.network.packet.S2CBloodTypesSyncPayload;
import com.blib.mod.common.registry.init.BLibGameRules;

/**
 * Nov 26 - the server's whole part in advanced blood: when the {@code advancedBlood} game rule is on, every hurt that
 * draws blood sends one small packet to the players who can see it. Everything else - spray, stains, pools, trails,
 * footprints - is drawn on each player's own game, so the server keeps no blood state and does no blood work per tick
 * beyond one rule check a second.
 */
public final class BloodServer {

    /** Hits weaker than this make no blood (a scratch). */
    private static final float MIN_DAMAGE = 0.5F;

    private static boolean lastSentRule;

    private static int lastSentVersion = -1;

    private BloodServer() {}

    public static boolean isEnabled(MinecraftServer server) {
        return server.getGameRules().getBoolean(BLibGameRules.ADVANCED_BLOOD);
    }

    /** Called after a hurt has gone through, with how much health it really took. */
    public static void onHurt(LivingEntity victim, DamageSource source, float taken) {
        if (!(victim.level() instanceof ServerLevel level) || taken < MIN_DAMAGE || !isEnabled(level.getServer())) {
            return;
        }

        var category = DamageCategory.of(source);

        if (category == DamageCategory.NONE || !BloodTypeRegistry.SERVER.of(victim).bleeds()) {
            return;
        }

        var hit = HitResolver.resolve(victim, source);
        var offset = hit.impact().subtract(victim.position());
        var attacker = HitResolver.melee(source, victim);
        var payload = new S2CBloodHitPayload(
            victim.getId(),
            attacker == null ? -1 : attacker.getId(),
            (float) offset.x,
            (float) offset.y,
            (float) offset.z,
            (float) hit.direction().x,
            (float) hit.direction().y,
            (float) hit.direction().z,
            taken,
            hit.speed(),
            category.ordinal(),
            victim.isDeadOrDying(),
            victim.getRandom().nextInt()
        );
        BLib.MOD.networking().sendToAllClientsTrackingEntity(victim, payload);
    }

    /** Once a second: resend when the rule was flipped or the data packs were reloaded. */
    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 != 0) {
            return;
        }

        var rule = isEnabled(server);
        var version = BloodTypeRegistry.SERVER.version();

        if (rule != lastSentRule || version != lastSentVersion) {
            lastSentRule = rule;
            lastSentVersion = version;
            BLib.MOD.networking().sendToAllClients(server, snapshot(server));
        }
    }

    public static void onJoin(ServerPlayer player) {
        BLib.MOD.networking().sendToClient(player, snapshot(player.server));
    }

    public static void onServerStopped() {
        lastSentRule = false;
        lastSentVersion = -1;
    }

    private static S2CBloodTypesSyncPayload snapshot(MinecraftServer server) {
        return S2CBloodTypesSyncPayload.of(isEnabled(server), BloodTypeRegistry.SERVER.all());
    }
}
