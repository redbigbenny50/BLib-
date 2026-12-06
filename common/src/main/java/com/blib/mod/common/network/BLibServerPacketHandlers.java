package com.blib.mod.common.network;

import com.blib.api.common.network.v1.NetworkHandler;
import com.blib.api.common.registry.v1.impl.BLibNetworkRegistry;
import com.blib.mod.BLib;
import com.blib.mod.common.animation_sync.BLibItemAnimationClientHandler;
import com.blib.mod.common.animation_sync.S2CItemAnimationPayload;
import com.blib.mod.common.network.packet.C2SGOAPTrackPayload;
import com.blib.mod.common.network.packet.S2CChunkClaimsSyncPayload;
import com.blib.mod.common.network.packet.S2CClaimHudEventPayload;
import com.blib.mod.common.network.packet.S2CEntityDataSyncPayload;
import com.blib.mod.common.network.packet.S2CFactionMetadataSyncPayload;
import com.blib.mod.common.network.packet.S2CGOAPDebugPayload;
import com.blib.mod.common.network.packet.S2CLimbDefinitionsSyncPayload;
import com.blib.mod.common.network.packet.S2CPathfindingNavDebugPayload;
import com.blib.mod.common.network.packet.S2CPathfindingSearchDebugPayload;

public class BLibServerPacketHandlers {

    private static final BLibNetworkRegistry REGISTRY = BLib.MOD.registries().createNetworkRegistry();

    public static void initialize() {
        // Nov 30 - the settings screen (/avp <module> settings).
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromClient<>(
                com.blib.mod.common.network.packet.C2SSettingsPayload.TYPE,
                com.blib.mod.common.network.packet.C2SSettingsPayload.CODEC,
                com.blib.mod.common.settings.BLibSettingsServer::handle
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                com.blib.mod.common.network.packet.S2CSettingsPayload.TYPE,
                com.blib.mod.common.network.packet.S2CSettingsPayload.CODEC,
                (payload, player) -> com.blib.api.client.settings.v1.SettingsScreen.onPayload(payload)
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromClient<>(
                C2SGOAPTrackPayload.TYPE,
                C2SGOAPTrackPayload.CODEC,
                BLibServerListener::handleGOAPTrack
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                S2CChunkClaimsSyncPayload.TYPE,
                S2CChunkClaimsSyncPayload.CODEC,
                BLibClientListener::handleChunkClaimsSync
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                S2CClaimHudEventPayload.TYPE,
                S2CClaimHudEventPayload.CODEC,
                BLibClientListener::handleClaimHudEvent
            )
        );

        // ⚠ ADDED with the animation_sync package. This line and the packet direction are the only edits
        // outside com.blib.mod.common.animation_sync, so the feature lifts out cleanly.
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                S2CItemAnimationPayload.TYPE,
                S2CItemAnimationPayload.CODEC,
                (payload, player) -> BLibItemAnimationClientHandler.handle(payload)
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                S2CEntityDataSyncPayload.TYPE,
                S2CEntityDataSyncPayload.CODEC,
                BLibClientListener::handleEntityDataSync
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                S2CFactionMetadataSyncPayload.TYPE,
                S2CFactionMetadataSyncPayload.CODEC,
                BLibClientListener::handleFactionMetadataSync
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                S2CGOAPDebugPayload.TYPE,
                S2CGOAPDebugPayload.CODEC,
                BLibClientListener::handleGOAPDebug
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                S2CLimbDefinitionsSyncPayload.TYPE,
                S2CLimbDefinitionsSyncPayload.CODEC,
                BLibClientListener::handleLimbDefinitionsSync
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                S2CPathfindingSearchDebugPayload.TYPE,
                S2CPathfindingSearchDebugPayload.CODEC,
                BLibClientListener::handlePathfindingSearchDebug
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                S2CPathfindingNavDebugPayload.TYPE,
                S2CPathfindingNavDebugPayload.CODEC,
                BLibClientListener::handlePathfindingNavDebug
            )
        );

        // Nov 28 - the server's limb hitbox data files (solid / platform limbs, and the real tags in F3+B).
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                com.blib.mod.common.network.packet.S2CLimbHitboxSettingsSyncPayload.TYPE,
                com.blib.mod.common.network.packet.S2CLimbHitboxSettingsSyncPayload.CODEC,
                (payload, player) -> com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxSettingsRegistry.replaceFromServer(
                    payload.toFiles()
                )
            )
        );

        // Dec 1 - facade covers on other mods' pipes.
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                com.blib.mod.common.network.packet.S2CExternalFacadeCoversPayload.TYPE,
                com.blib.mod.common.network.packet.S2CExternalFacadeCoversPayload.CODEC,
                (payload, player) -> com.blib.mod.client.facade.ExternalFacadeCoversClient.onCovers(payload)
            )
        );

        // Nov 26 - advanced blood. The handlers only touch client classes when they run, which is only on a client.
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                com.blib.mod.common.network.packet.S2CBloodTypesSyncPayload.TYPE,
                com.blib.mod.common.network.packet.S2CBloodTypesSyncPayload.CODEC,
                (payload, player) -> com.blib.mod.client.blood.BloodClient.onTypes(payload)
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                com.blib.mod.common.network.packet.S2CBloodHitPayload.TYPE,
                com.blib.mod.common.network.packet.S2CBloodHitPayload.CODEC,
                (payload, player) -> com.blib.mod.client.blood.BloodClient.onHit(payload)
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                com.blib.mod.common.network.packet.S2CBloodRecordsPayload.TYPE,
                com.blib.mod.common.network.packet.S2CBloodRecordsPayload.CODEC,
                (payload, player) -> com.blib.mod.client.blood.BloodClient.onRecords(payload)
            )
        );
        REGISTRY.registerPacketHandler(
            new NetworkHandler.FromServer<>(
                com.blib.mod.common.network.packet.S2CBloodWeaponPayload.TYPE,
                com.blib.mod.common.network.packet.S2CBloodWeaponPayload.CODEC,
                (payload, player) -> com.blib.mod.client.blood.BloodClient.onWeapon(payload)
            )
        );
    }
}
