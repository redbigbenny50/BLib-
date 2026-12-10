package com.blib.mod.common.network;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxColliders;
import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxSettingsRegistry;
import com.blib.mod.BLib;
import com.blib.mod.common.network.packet.S2CLimbHitboxSettingsSyncPayload;

/**
 * Keeps players' copies of the {@code blib_hitboxes} data files the same as the server's: sent on join, and again to
 * everyone after a data-pack reload (one number compared once a second).
 */
public final class LimbHitboxSettingsSync {

    private static int lastSentVersion = -1;

    private LimbHitboxSettingsSync() {}

    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 != 0) {
            return;
        }

        var version = LimbHitboxSettingsRegistry.version();

        if (version != lastSentVersion) {
            lastSentVersion = version;
            BLib.MOD.networking().sendToAllClients(server, snapshot());
        }

        // Limb definitions too: they were sent only on join, so players kept old ones after a data pack reload.
        var limbVersion = com.blib.internal.common.dismemberment.LimbDefinitionDataLoader.version();

        if (limbVersion != lastSentLimbVersion) {
            lastSentLimbVersion = limbVersion;
            BLib.MOD.networking()
                .sendToAllClients(server, com.blib.mod.common.network.packet.S2CLimbDefinitionsSyncPayload.snapshotFromRegistry());
        }
    }

    private static int lastSentLimbVersion = -1;

    public static void onJoin(ServerPlayer player) {
        BLib.MOD.networking().sendToClient(player, snapshot());
    }

    public static void onServerStopped() {
        lastSentVersion = -1;
        lastSentLimbVersion = -1;
        LimbHitboxColliders.reset();
    }

    private static S2CLimbHitboxSettingsSyncPayload snapshot() {
        return S2CLimbHitboxSettingsSyncPayload.of(LimbHitboxSettingsRegistry.all());
    }
}
