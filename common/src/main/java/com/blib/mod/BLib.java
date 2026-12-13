package com.blib.mod;

import net.minecraft.core.BlockPos;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.ApiStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Function;

import com.blib.api.BLibAPI;
import com.blib.api.common.block.v1.BlockBreakProgressManager;
import com.blib.api.common.data_sync.v1.DataContainer;
import com.blib.api.common.data_sync.v1.model.DataUser;
import com.blib.api.common.dismemberment.v1.builtin.BuiltInLimbDrops;
import com.blib.api.common.dismemberment.v1.builtin.BuiltInSpawnFunctions;
import com.blib.api.common.event.v1.BLibFactionDataChangedEvent;
import com.blib.api.common.faction.v1.Faction;
import com.blib.api.common.faction.v1.FactionMember;
import com.blib.api.common.faction.v1.ProtectionMode;
import com.blib.api.common.faction.v1.RelationshipState;
import com.blib.api.common.mod.v1.BLibMod;
import com.blib.api.common.pathfinding.v1.cache.TerrainCacheRegistry;
import com.blib.api.common.reputation.v1.ReputationKey;
import com.blib.api.common.server.v1.ServerScheduler;
import com.blib.internal.client.render.armor.compat.ShoulderSurfingCompat;
import com.blib.internal.client.territory.compat.XaeroWorldMapCompat;
import com.blib.internal.common.diagnostics.BLibDiagnosticSwitches;
import com.blib.internal.common.entityreference.BLibEntityReferenceManager;
import com.blib.internal.common.event.BLibGlobalEvents;
import com.blib.internal.common.faction.BLibFactionManager;
import com.blib.internal.common.property.BLibPropertyContainerSaveHandler;
import com.blib.internal.common.reputation.BLibReputationManager;
import com.blib.internal.common.storage.BLibDataStoreManager;
import com.blib.internal.common.territory.BLibPlayerClaimContestNotifier;
import com.blib.internal.common.territory.BLibPlayerClaimManager;
import com.blib.internal.common.territory.BLibTerritoryContestManager;
import com.blib.internal.common.territory.BLibTerritoryManager;
import com.blib.mod.common.gameplay.goap.GOAPDebugTracker;
import com.blib.mod.common.network.BLibPacketDirections;
import com.blib.mod.common.network.BLibServerPacketHandlers;
import com.blib.mod.common.network.packet.S2CLimbDefinitionsSyncPayload;
import com.blib.mod.common.property.BLibModPropertyAccess;
import com.blib.mod.common.registry.init.BLibBlockEntityTypes;
import com.blib.mod.common.registry.init.BLibBlocks;
import com.blib.mod.common.registry.init.BLibCommands;
import com.blib.mod.common.registry.init.BLibDataComponents;
import com.blib.mod.common.registry.init.BLibDataStoreTypes;
import com.blib.mod.common.registry.init.BLibDataSyncKeys;
import com.blib.mod.common.registry.init.BLibEntityTypes;
import com.blib.mod.common.registry.init.BLibFactionDataTypes;
import com.blib.mod.common.registry.init.BLibGameRules;
import com.blib.mod.common.registry.init.BLibLootItemConditionTypes;
import com.blib.mod.common.registry.init.BLibPropertyContainerTypes;
import com.blib.mod.common.registry.init.BLibReloadListeners;
import com.blib.mod.common.registry.init.BLibTerritoryDataStoreTypes;
import com.blib.mod.common.territory.ClaimAwarenessTracker;

@ApiStatus.Internal
public class BLib {

    public static final Logger LOGGER = LoggerFactory.getLogger(BLib.class);

    public static final String MOD_ID = "blib";

    public static final BLibMod MOD = BLibAPI.createMod(MOD_ID);

    /** Players who have had every faction's metadata this login. */
    private static final java.util.Set<java.util.UUID> FACTION_METADATA_SENT = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static void initialize() {
        ShoulderSurfingCompat.init();
        XaeroWorldMapCompat.init();

        LOGGER.info("Initializing BLib for platform '{}'", BLibAPI.getModLoaderType());

        if (!BLibDiagnosticSwitches.CHUNK_EVENTS_ENABLED) {
            LOGGER.warn(
                "[BLib] DIAGNOSTIC MODE: -D{}=false - chunk load/unload/save events are OFF. Chunk-scoped BLib data "
                    + "(territory claims etc.) will not load or save per chunk this session. Use a TEST WORLD only.",
                BLibDiagnosticSwitches.CHUNK_EVENTS_PROPERTY
            );
        }

        BLibGameRules.initialize();
        BLibModPropertyAccess.INSTANCE.save();

        BLib.MOD.initialize(BLib::runInitialization);
    }

    private static void runInitialization() {
        BLibBlockEntityTypes.initialize();
        BLibBlocks.initialize();
        BLibCommands.initialize();
        BLibDataComponents.initialize();
        BLibDataSyncKeys.initialize();
        BLibDataStoreTypes.initialize();
        BLibEntityTypes.initialize();
        BLibFactionDataTypes.initialize();
        BLibLootItemConditionTypes.initialize();
        BLibTerritoryDataStoreTypes.initialize();
        BLibPacketDirections.initialize();
        BLibPropertyContainerTypes.initialize();
        BLibReloadListeners.initialize();
        com.blib.mod.common.registry.init.BLibSoundEvents.initialize();
        BLibServerPacketHandlers.initialize();

        // Depends on entity types being registered. Built-in limb definitions are data-driven (see
        // resources/data/minecraft/blib_limbs and resources/assets/minecraft/blib_limb_visuals); this call only
        // registers the function-typed spawn offsets that can't be expressed in JSON, keyed by limb id.
        BuiltInSpawnFunctions.register();
        BuiltInLimbDrops.register();

        BLibEntityReferenceManager.INSTANCE.registerOwner(BLibFactionManager.INSTANCE);
        BLibEntityReferenceManager.INSTANCE.registerOwner(BLibReputationManager.INSTANCE);

        BLib.MOD.events().onPlayerStartTrackingEntity().register(BLib::syncDataForTrackedEntity);
        // TODO: this runs for both client and server levels.
        BLib.MOD.events().postLevelTick().register(ServerScheduler::tick);
        BLib.MOD.events().postLevelTick().register(com.blib.mod.common.territory.ClaimAwarenessTracker::tick);
        BLib.MOD.events().postLevelTick().register(BLibTerritoryContestManager.INSTANCE::tick);
        BLib.MOD.events().postLevelTick().register(BLibPlayerClaimContestNotifier.INSTANCE::tick);
        // TODO: this runs for both client and server levels.
        BLib.MOD.events().postLevelTick().register(BlockBreakProgressManager::tick);

        // Advanced blood. The server half is one rule/data check a second; the client half runs the drawing.
        // The client class is only touched inside the client branch, so a dedicated server never loads it.
        BLib.MOD.events().postLevelTick().register(level -> {
            if (level.isClientSide) {
                com.blib.mod.client.blood.BloodClient.tick(level);
            } else if (level instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                // Each dimension keeps its own blood; nothing happens here until something has bled.
                com.blib.mod.common.blood.BloodServer.tickLevel(serverLevel);

                if (level.dimension() != Level.OVERWORLD) {
                    return;
                }

                com.blib.mod.common.blood.BloodServer.tick(level.getServer());
                // Limb hitbox data files follow a data-pack reload out to the players.
                com.blib.mod.common.network.LimbHitboxSettingsSync.tick(level.getServer());
            }
        });
        BLib.MOD.events().onServerStopped().register(server -> com.blib.mod.common.blood.BloodServer.onServerStopped());
        BLib.MOD.events().onServerStopped().register(server -> com.blib.mod.common.network.LimbHitboxSettingsSync.onServerStopped());
        BLib.MOD.events().onServerStopped().register(server -> com.blib.api.common.threat.v1.ThreatBeacons.clear());
        BLib.MOD.events().onTagsUpdated().register((registryAccess, fromClientPacket) -> {
            if (fromClientPacket) {
                com.blib.api.common.blood.v1.BloodTypeRegistry.CLIENT.clearCache();
            } else {
                com.blib.api.common.blood.v1.BloodTypeRegistry.SERVER.clearCache();
            }
        });

        BLib.MOD.events().postLevelTick().register(level -> {
            if (!level.isClientSide && level.dimension() == Level.OVERWORLD) {
                GOAPDebugTracker.INSTANCE.tick(level.getServer());
            }
        });

        BLib.MOD.events().postLevelTick().register(level -> {
            if (!level.isClientSide && level.dimension() == Level.OVERWORLD) {
                BLibEntityReferenceManager.INSTANCE.tick(level.getServer());
                BLibTerritoryManager.INSTANCE.flushPendingClaimStoreSaves(level.getServer());
                // Forget terrain caches of dimensions a mod unloaded while the server runs.
                if (level.getServer().getTickCount() % 200 == 0) {
                    TerrainCacheRegistry.pruneUnloaded(level.getServer());
                }
            }
        });

        BLib.MOD.events().onChunkSave().register(BLibDataStoreManager.INSTANCE::saveChunkData);
        // The settings screen (/avp <module> settings): BLib's own page, and mob stats set there reach every
        // mob as it joins a world.
        com.blib.mod.common.settings.BLibSettingsModule.register();
        BLib.MOD.events().onEntityLoad().register(com.blib.api.common.settings.v1.MobStats::onEntityLoad);
        // The one screen listener the pause-menu buttons (AVP Settings, Factions) run through, registered inside BLib's
        // initialisation window; client code adds its hooks to ScreenInitHooks later. Client only: linking the method
        // reference loads the screen-hook classes, which name client-only screen types.
        if (com.blib.api.BLibAPI.getDistributionType() == com.blib.api.common.mod.v1.model.DistributionEnvironmentType.CLIENT) {
            BLib.MOD.events().postScreenInit().register(com.blib.api.client.event.v1.ScreenInitHooks::fire);
        }
        BLib.MOD.events().onChunkUnload().register(BLibDataStoreManager.INSTANCE::onChunkUnload);
        BLib.MOD.events().onServerSave().register(BLibTerritoryManager.INSTANCE::flushPendingClaimStoreSaves);
        BLib.MOD.events().onServerSave().register(BLibDataStoreManager.INSTANCE::saveGlobalData);
        BLib.MOD.events().onServerSave().register(BLibPropertyContainerSaveHandler.INSTANCE::save);
        BLib.MOD.events().onLevelSave().register(BLibDataStoreManager.INSTANCE::saveLevelData);
        BLib.MOD.events().onServerStopped().register(BLibTerritoryManager.INSTANCE::flushPendingClaimStoreSaves);
        BLib.MOD.events().onServerStopped().register(BLibDataStoreManager.INSTANCE::onServerStopped);
        BLib.MOD.events().onServerStopped().register(BLibPlayerClaimContestNotifier.INSTANCE::clear);
        BLib.MOD.events().onServerStopped().register(server -> com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.clear());
        BLib.MOD.events().onServerStopped().register(GOAPDebugTracker.INSTANCE::clear);
        BLib.MOD.events().onServerStopped().register(server -> {
            ClaimAwarenessTracker.clear();
            ServerScheduler.clear();
            com.blib.internal.common.perf.BLibPerfProfiler.onServerStopped();
            com.blib.internal.common.goap.BLibGoapErrors.clear();
            FACTION_METADATA_SENT.clear();
        });
        // A player logging out leaves their claim HUD state and climb debug watch behind; drop them so a relog resends
        // settings and notices.
        BLib.MOD.events().onEntityRemove().register((entity, reason) -> {
            if (
                entity instanceof net.minecraft.server.level.ServerPlayer player
                    && reason == net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_WITH_PLAYER
            ) {
                ClaimAwarenessTracker.onPlayerDisconnect(player.getUUID());
                FACTION_METADATA_SENT.remove(player.getUUID());
                // Climb logging is per watcher; left on for a player who has gone, it kept every climbing mob logging.
                com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.setWatching(player.getUUID(), false);
            }
        });
        // Release every world's terrain caches; see TerrainCacheRegistry.clear() for why this is safe.
        BLib.MOD.events().onServerStopped().register(server -> TerrainCacheRegistry.clear());
        // The client territory and faction caches are cleared by the claim HUD on disconnect, on the client thread.
        // They
        // used to be cleared here too, from the integrated server's thread while the client thread was still reading
        // them.

        BLib.MOD.events()
            .onServerStarted()
            .register(server -> {
                BLibFactionManager.INSTANCE.load(server);
                for (var listener : BLibGlobalEvents.FACTIONS_LOADED.listeners()) {
                    listener.invoke(server);
                }
                BLibReputationManager.INSTANCE.load(server);
                BLibEntityReferenceManager.INSTANCE.load(server);
            });
        BLib.MOD.events()
            .onServerSave()
            .register(server -> {
                BLibFactionManager.INSTANCE.save(server);
                BLibReputationManager.INSTANCE.save(server);
                BLibEntityReferenceManager.INSTANCE.save(server);
            });
        BLib.MOD.events()
            .onServerStopped()
            .register(server -> {
                BLibEntityReferenceManager.INSTANCE.clear(server);
                BLibFactionManager.INSTANCE.clear(server);
                BLibReputationManager.INSTANCE.clear(server);
            });

        BLib.MOD.events().onServerStarted().register(BLibTerritoryManager.INSTANCE::onServerStarted);
        BLib.MOD.events().onServerStarted().register(BLibPlayerClaimManager.INSTANCE::syncAllTerritory);
        BLibTerritoryContestManager.INSTANCE.registerListener(BLibPlayerClaimContestNotifier.INSTANCE);
        BLib.MOD.events().onServerStopped().register(BLibTerritoryManager.INSTANCE::onServerStopped);
        BLib.MOD.events().onChunkLoad().register(BLibTerritoryManager.INSTANCE::onChunkLoaded);
        BLib.MOD.events().onChunkLoad().register(BLibEntityReferenceManager.INSTANCE::onChunkLoaded);
        BLib.MOD.events()
            .onChunkLoad()
            .register(
                (level, chunk) -> com.blib.api.common.pathfinding.v1.cache.BlockChangeLog.recordChunkLoaded(level, chunk.getPos())
            );
        BLib.MOD.events().onChunkUnload().register(BLibTerritoryManager.INSTANCE::onChunkUnloaded);
        // Terrain classification is kept only for loaded chunks; see TerrainCacheRegistry.onChunkUnload.
        BLib.MOD.events()
            .onChunkUnload()
            .register(
                (level, chunk) -> TerrainCacheRegistry.onChunkUnload(level, chunk.getPos().x, chunk.getPos().z)
            );

        // A chunk's claims are sent to each player when vanilla sends them the chunk (MixinPlayerChunkSender), not on
        // the server's chunk load: a chunk kept loaded by someone else never loads again for a player who arrives
        // later.

        BLib.MOD.events()
            .onChunkClaimAdded()
            .register(BLibTerritoryManager.INSTANCE::onClaimAdded);

        BLib.MOD.events()
            .onChunkClaimRemoved()
            .register(BLibTerritoryManager.INSTANCE::onClaimRemoved);

        BLib.MOD.events()
            .onChunkClaimAdded()
            .register((level, pos, claimant) -> {
                // Every player, not just this dimension's: the client keeps claims for every dimension (the payload
                // names it), and a player elsewhere would otherwise keep a stale claim on their map until they relog.
                for (var player : level.getServer().getPlayerList().getPlayers()) {
                    var payload = BLibTerritoryManager.INSTANCE.buildSyncPayloadForPlayer(level, pos, player);
                    BLib.MOD.networking().sendToClient(player, payload);
                }
            });

        BLib.MOD.events()
            .onChunkClaimRemoved()
            .register((level, pos, claimant) -> {
                // Every player, not just this dimension's: the client keeps claims for every dimension (the payload
                // names it), and a player elsewhere would otherwise keep a stale claim on their map until they relog.
                for (var player : level.getServer().getPlayerList().getPlayers()) {
                    var payload = BLibTerritoryManager.INSTANCE.buildSyncPayloadForPlayer(level, pos, player);
                    BLib.MOD.networking().sendToClient(player, payload);
                }
            });

        BLib.MOD.events()
            .preBlockBreak()
            .register(BLib::handleBlockBreakProtection);

        BLib.MOD.events()
            .onFactionRemove()
            .register(factionId -> BLibReputationManager.INSTANCE.removeReputation(ReputationKey.faction(factionId)));

        BLib.MOD.events()
            .onFactionRemove()
            .register(BLibTerritoryManager.INSTANCE::onFactionRemoved);

        BLib.MOD.events()
            .onFactionDataChanged()
            .register((factionId, kind) -> {
                if (kind == BLibFactionDataChangedEvent.Kind.CLAIM_VISIBILITY) {
                    BLibTerritoryManager.INSTANCE.syncClaimsForFactionToAllPlayers(factionId);
                }
                if (
                    kind == BLibFactionDataChangedEvent.Kind.NAME
                        || kind == BLibFactionDataChangedEvent.Kind.COLOR
                        || kind == BLibFactionDataChangedEvent.Kind.CLAIM_MAP_STYLE
                ) {
                    BLibFactionManager.INSTANCE.syncFactionMetadataToAllClients(factionId);
                }
            });

        BLib.MOD.events()
            .onFactionRelationshipChanged()
            .register((factionA, factionB, oldState, newState) -> {
                BLibTerritoryManager.INSTANCE.syncClaimsForFactionPairToAllPlayers(factionA, factionB);
            });

        BLib.MOD.events()
            .onFactionMemberChanged()
            .register((factionId, member, added) -> {
                if (member instanceof FactionMember.Entity entityMember) {
                    BLibTerritoryManager.INSTANCE.syncClaimsAffectedByMembershipChange(factionId, entityMember.uuid());
                }
            });

        BLib.MOD.events()
            .onEntityLoad()
            .register(entity -> {
                if (entity instanceof ServerPlayer player) {
                    // A TickTask is not a delay: the server runs it at its next idle moment, normally within this tick.
                    // Nothing here needs to wait; the login packets are already out.
                    player.server.tell(
                        new TickTask(
                            player.server.getTickCount() + 20,
                            () -> {
                                // connection is never cleared, so also check the player is still online: one who
                                // left before this ran would otherwise be marked as sent after their logout cleared
                                // the mark, and never get faction names again until the server restarts.
                                if (player.connection != null && !player.hasDisconnected()) {
                                    // Every faction's metadata once per login; respawns and portal trips reuse what the
                                    // client already holds, and later changes are pushed to everyone as they happen.
                                    if (FACTION_METADATA_SENT.add(player.getUUID())) {
                                        BLibFactionManager.INSTANCE.syncAllFactionMetadataToPlayer(player);
                                    }
                                    BLibTerritoryManager.INSTANCE.syncClaimsAroundPlayer(
                                        player,
                                        Math.max(16, player.server.getPlayerList().getViewDistance() + 2)
                                    );
                                    BLib.MOD.networking()
                                        .sendToClient(
                                            player,
                                            S2CLimbDefinitionsSyncPayload
                                                .snapshotFromRegistry()
                                        );
                                    com.blib.mod.common.blood.BloodServer.onJoin(player);
                                    com.blib.mod.common.network.LimbHitboxSettingsSync.onJoin(player);
                                    // A player never tracks itself, and the client builds a new player with default
                                    // values on every login, respawn and portal trip, so send all of its own synced
                                    // values here (genes such as climbing are read from them on its own client).
                                    ((DataUser) player).getDataContainer()
                                        .syncToClient(player, DataContainer.SyncType.ALL, player);
                                }
                            }
                        )
                    );
                }
            });

        BLib.MOD.events()
            .onEntityLoad()
            .register(entity -> {
                if (entity.level().isClientSide) {
                    return;
                }

                BLibEntityReferenceManager.INSTANCE.onEntityLoaded(entity);

                var uuid = entity.getUUID();
                var factionIds = BLibFactionManager.INSTANCE.getFactionIds(uuid);

                for (var factionId : factionIds) {
                    var faction = BLibFactionManager.INSTANCE.get(factionId);

                    if (faction != null && faction.data() != null) {
                        faction.data().onMemberLoaded(entity);
                    }
                }
            });

        BLib.MOD.events()
            .onEntityRemove()
            .register((entity, reason) -> {
                if (entity.level().isClientSide) {
                    return;
                }

                // A GOAP actor discarded or changing dimension: its running actions' onFinish cleanup (reservations,
                // claimed eggs, carried flags) runs now, as it does on death. Not for an unload reason: the mob is
                // saved and replans when it loads. A mob discarded while its chunk unloads (avp_alien banks members
                // that way) does run them, which is wanted since it never comes back to release its claims, so a
                // cleanup that touches blocks must check the chunk is loaded first (see NeoMoveToPosAction).
                if (
                    (reason == Entity.RemovalReason.DISCARDED || reason == Entity.RemovalReason.CHANGED_DIMENSION)
                        && entity instanceof com.blib.internal.common.goap.GoapAgentHolder holder
                ) {
                    holder.blib$finishPlansOnLeave();
                }

                switch (reason) {
                    case KILLED, DISCARDED -> {
                        if (entity instanceof Player) {
                            return;
                        }

                        BLibEntityReferenceManager.INSTANCE.removeEntityReferences(entity.getUUID());
                    }
                    case UNLOADED_TO_CHUNK, UNLOADED_WITH_PLAYER -> {
                        var uuid = entity.getUUID();
                        var factionIds = BLibFactionManager.INSTANCE.getFactionIds(uuid);
                        BLibEntityReferenceManager.INSTANCE.onEntityUnloaded(entity);

                        for (var factionId : factionIds) {
                            var faction = BLibFactionManager.INSTANCE.get(factionId);

                            if (faction != null && faction.data() != null) {
                                faction.data().onMemberUnloaded(entity);
                            }
                        }
                    }
                    case CHANGED_DIMENSION -> {
                        var uuid = entity.getUUID();
                        var factionIds = BLibFactionManager.INSTANCE.getFactionIds(uuid);

                        for (var factionId : factionIds) {
                            var faction = BLibFactionManager.INSTANCE.get(factionId);

                            if (faction != null && faction.data() != null) {
                                faction.data().onMemberUnloaded(entity);
                            }
                        }
                    }
                }
            });
    }

    private static boolean handleBlockBreakProtection(
        Level level,
        Player player,
        BlockPos blockPos,
        BlockState blockState
    ) {
        return checkProtection(level, player, blockPos, Faction::blockBreakProtection);
    }

    public static boolean checkBlockInteractProtection(
        Level level,
        Player player,
        BlockPos blockPos
    ) {
        return checkProtection(level, player, blockPos, Faction::blockInteractProtection);
    }

    public static boolean checkEntityInteractProtection(
        Level level,
        Player player,
        BlockPos entityPos
    ) {
        return checkProtection(level, player, entityPos, Faction::entityInteractProtection);
    }

    public static boolean checkNonLivingEntityAttackProtection(
        Level level,
        Player player,
        BlockPos entityPos
    ) {
        return checkProtection(level, player, entityPos, Faction::nonLivingEntityAttackProtection);
    }

    public static boolean checkPvpProtection(
        Level level,
        BlockPos pos
    ) {
        if (level.isClientSide || !(level instanceof ServerLevel serverLevel)) {
            return true;
        }

        var chunkPos = new ChunkPos(pos);
        var claimants = BLibTerritoryManager.INSTANCE.getClaimants(serverLevel, chunkPos);

        for (var factionId : claimants) {
            var faction = BLibFactionManager.INSTANCE.get(factionId);

            if (faction != null && !faction.allowPvp()) {
                return false;
            }
        }

        return true;
    }

    private static boolean checkProtection(
        Level level,
        Player player,
        BlockPos blockPos,
        Function<Faction<?>, ProtectionMode> protectionGetter
    ) {
        if (level.isClientSide || !(level instanceof ServerLevel serverLevel)) {
            return true;
        }
        if (!serverLevel.getGameRules().getBoolean(BLibGameRules.TERRITORY_BUILD_PROTECTION)) {
            return true;
        }

        var chunkPos = new ChunkPos(blockPos);
        var claimants = BLibTerritoryManager.INSTANCE.getClaimants(serverLevel, chunkPos);

        if (claimants.isEmpty()) {
            return true;
        }

        var playerUuid = player.getUUID();
        var playerFactionIds = BLibFactionManager.INSTANCE.getFactionIds(playerUuid);

        for (var claimantFactionId : claimants) {
            var playerClaimOwner = BLibPlayerClaimManager.getPlayerClaimOwner(claimantFactionId);
            if (
                playerClaimOwner != null
                    && BLibPlayerClaimManager.INSTANCE.canAccess(serverLevel.getServer(), playerClaimOwner, playerUuid)
            ) {
                continue;
            }

            var faction = BLibFactionManager.INSTANCE.get(claimantFactionId);

            if (faction == null) {
                continue;
            }

            var protection = protectionGetter.apply(faction);

            if (protection == ProtectionMode.PUBLIC) {
                continue;
            }

            if (playerFactionIds.contains(claimantFactionId)) {
                continue;
            }

            if (protection == ProtectionMode.ALLIED) {
                var isAllied = false;

                for (var playerFactionId : playerFactionIds) {
                    if (
                        BLibFactionManager.INSTANCE.getRelationship(
                            playerFactionId,
                            claimantFactionId
                        ) == RelationshipState.ALLIED
                    ) {
                        isAllied = true;
                        break;
                    }
                }

                if (isAllied) {
                    continue;
                }
            }

            return false;
        }

        return true;
    }

    private static void syncDataForTrackedEntity(Entity trackedEntity, Player player) {
        // Every entity can carry synced values (acid pools do), so a new watcher gets them all, living or not.
        // Nothing is sent when the entity has no network-synced values.
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            ((DataUser) trackedEntity).getDataContainer()
                .syncToClient(trackedEntity, DataContainer.SyncType.ALL, serverPlayer);
        }

        // Blood already on its weapon.
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            com.blib.mod.common.blood.BloodServer.onStartTracking(trackedEntity, serverPlayer);
        }
    }
}
