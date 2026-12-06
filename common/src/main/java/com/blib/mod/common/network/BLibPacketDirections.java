package com.blib.mod.common.network;

import com.blib.api.common.network.v1.PacketDirection;
import com.blib.api.common.registry.v1.impl.BLibNetworkRegistry;
import com.blib.mod.BLib;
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

public class BLibPacketDirections {

    private static final BLibNetworkRegistry REGISTRY = BLib.MOD.registries().createNetworkRegistry();

    public static void initialize() {
        // Nov 30 - the settings screen.
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(
                com.blib.mod.common.network.packet.S2CSettingsPayload.TYPE,
                com.blib.mod.common.network.packet.S2CSettingsPayload.CODEC
            )
        );
        REGISTRY.registerPacketDirection(
            new PacketDirection.C2S<>(
                com.blib.mod.common.network.packet.C2SSettingsPayload.TYPE,
                com.blib.mod.common.network.packet.C2SSettingsPayload.CODEC
            )
        );
        // ⚠ ADDED: networked item animation. The whole feature lives in com.blib.mod.common.animation_sync;
        // this line and the client handler registration are the only edits outside that package.
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(S2CItemAnimationPayload.TYPE, S2CItemAnimationPayload.CODEC)
        );

        REGISTRY.registerPacketDirection(new PacketDirection.S2C<>(S2CChunkClaimsSyncPayload.TYPE, S2CChunkClaimsSyncPayload.CODEC));
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(S2CClaimHudEventPayload.TYPE, S2CClaimHudEventPayload.CODEC)
        );
        REGISTRY.registerPacketDirection(new PacketDirection.S2C<>(S2CEntityDataSyncPayload.TYPE, S2CEntityDataSyncPayload.CODEC));
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(S2CFactionMetadataSyncPayload.TYPE, S2CFactionMetadataSyncPayload.CODEC)
        );
        REGISTRY.registerPacketDirection(new PacketDirection.S2C<>(S2CGOAPDebugPayload.TYPE, S2CGOAPDebugPayload.CODEC));
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(S2CLimbDefinitionsSyncPayload.TYPE, S2CLimbDefinitionsSyncPayload.CODEC)
        );
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(S2CPathfindingSearchDebugPayload.TYPE, S2CPathfindingSearchDebugPayload.CODEC)
        );
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(S2CPathfindingNavDebugPayload.TYPE, S2CPathfindingNavDebugPayload.CODEC)
        );
        REGISTRY.registerPacketDirection(new PacketDirection.C2S<>(C2SGOAPTrackPayload.TYPE, C2SGOAPTrackPayload.CODEC));
        // Nov 28 - limb hitbox data files.
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(
                com.blib.mod.common.network.packet.S2CLimbHitboxSettingsSyncPayload.TYPE,
                com.blib.mod.common.network.packet.S2CLimbHitboxSettingsSyncPayload.CODEC
            )
        );
        // Dec 1 - facade covers on other mods' pipes.
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(
                com.blib.mod.common.network.packet.S2CExternalFacadeCoversPayload.TYPE,
                com.blib.mod.common.network.packet.S2CExternalFacadeCoversPayload.CODEC
            )
        );
        // Nov 26 - advanced blood.
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(
                com.blib.mod.common.network.packet.S2CBloodTypesSyncPayload.TYPE,
                com.blib.mod.common.network.packet.S2CBloodTypesSyncPayload.CODEC
            )
        );
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(
                com.blib.mod.common.network.packet.S2CBloodHitPayload.TYPE,
                com.blib.mod.common.network.packet.S2CBloodHitPayload.CODEC
            )
        );
        // Dec 6 - blood kept by the server: what a player missed, and the blood on weapons.
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(
                com.blib.mod.common.network.packet.S2CBloodRecordsPayload.TYPE,
                com.blib.mod.common.network.packet.S2CBloodRecordsPayload.CODEC
            )
        );
        REGISTRY.registerPacketDirection(
            new PacketDirection.S2C<>(
                com.blib.mod.common.network.packet.S2CBloodWeaponPayload.TYPE,
                com.blib.mod.common.network.packet.S2CBloodWeaponPayload.CODEC
            )
        );
    }
}
