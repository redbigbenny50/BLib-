package com.blib.mod.common.gameplay.goap;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.blib.api.common.goap.v1.GOAPUser;
import com.blib.mod.common.property.BLibModProperties;
import com.blib.mod.common.property.BLibModPropertyAccess;

@ApiStatus.Internal
public final class GOAPDebugTracker {

    public static final GOAPDebugTracker INSTANCE = new GOAPDebugTracker();

    public static int getWorldStatePageSize() {
        // At least 1: 0 (from /blib property or an edited blib.properties) divided by zero and crashed the server.
        return Math.max(1, BLibModPropertyAccess.INSTANCE.get(BLibModProperties.Debug.Render.Goap.WORLD_STATE_PAGE_SIZE));
    }

    private final Map<UUID, GOAPDebugTrackingState> trackingByPlayer = new ConcurrentHashMap<>();

    private final Set<UUID> diagnosticsEnabledEntityUuids = ConcurrentHashMap.newKeySet();

    private int tickCounter;

    private GOAPDebugTracker() {}

    public void tick(MinecraftServer server) {
        if (server.isDedicatedServer()) {
            tickCounter++;

            if (tickCounter < BLibModPropertyAccess.INSTANCE.get(BLibModProperties.Debug.Render.Goap.DEDICATED_TICK_INTERVAL)) {
                return;
            }

            tickCounter = 0;
        }

        // Drop tracking whose player has logged out, has lost the right to track (deopped since starting), or whose
        // mobs
        // are no longer in the player's world (a portal trip, or the mob died): the client cannot always tell us (a
        // disconnect sends nothing), so the server checks itself.
        var dropped = false;

        for (var iterator = trackingByPlayer.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            var player = server.getPlayerList().getPlayer(entry.getKey());

            if (
                player == null || !mayTrack(player)
                    || entry.getValue().entityUuids().stream().noneMatch(id -> player.serverLevel().getEntity(id) != null)
            ) {
                iterator.remove();
                dropped = true;

                // Tell a player who is still here, so the panel stops showing the gone mob's last state. Selected index
                // -1 marks "dropped": a normal payload can also have no agents (a tracked mob with no GOAP brain).
                if (player != null) {
                    com.blib.mod.BLib.MOD.networking()
                        .sendToClient(player, new com.blib.mod.common.network.packet.S2CGOAPDebugPayload(List.of(), -1, false, 0));
                }
            }
        }

        if (dropped || !trackingByPlayer.isEmpty()) {
            syncDiagnosticsEnabled(server);
        }

        for (var entry : trackingByPlayer.entrySet()) {
            var player = server.getPlayerList().getPlayer(entry.getKey());

            if (player != null) {
                GOAPDebugPayloadBuilder.buildAndSend(server, player, entry.getValue());
            }
        }
    }

    /**
     * Who may track: ops (level 2) or the single-player host, the same rule the start request checks
     * (BLibServerListener), so a player deopped mid-session stops receiving the debug data.
     */
    public static boolean mayTrack(ServerPlayer player) {
        return player.hasPermissions(2) || player.server.isSingleplayerOwner(player.getGameProfile());
    }

    public void track(UUID playerUuid, List<UUID> entityUuids) {
        trackingByPlayer.put(playerUuid, new GOAPDebugTrackingState(new ArrayList<>(entityUuids), 0));
    }

    public void track(UUID playerUuid, List<UUID> entityUuids, MinecraftServer server) {
        track(playerUuid, entityUuids);
        syncDiagnosticsEnabled(server);
    }

    public void untrack(UUID playerUuid) {
        trackingByPlayer.remove(playerUuid);
    }

    public void untrack(UUID playerUuid, MinecraftServer server) {
        untrack(playerUuid);
        syncDiagnosticsEnabled(server);
    }

    public int next(UUID playerUuid) {
        var state = trackingByPlayer.get(playerUuid);

        if (state == null || state.entityUuids().isEmpty()) {
            return -1;
        }

        state.setSelectedIndex((state.selectedIndex() + 1) % state.entityUuids().size());
        return state.selectedIndex();
    }

    public int previous(UUID playerUuid) {
        var state = trackingByPlayer.get(playerUuid);

        if (state == null || state.entityUuids().isEmpty()) {
            return -1;
        }

        state.setSelectedIndex((state.selectedIndex() - 1 + state.entityUuids().size()) % state.entityUuids().size());
        return state.selectedIndex();
    }

    public @Nullable GOAPDebugTrackingState getTrackingState(UUID playerUuid) {
        return trackingByPlayer.get(playerUuid);
    }

    public List<ServerPlayer> playersTracking(MinecraftServer server, UUID entityUuid) {
        var players = new ArrayList<ServerPlayer>();
        for (var entry : trackingByPlayer.entrySet()) {
            if (!entry.getValue().entityUuids().contains(entityUuid)) {
                continue;
            }

            var player = server.getPlayerList().getPlayer(entry.getKey());
            if (player != null) {
                players.add(player);
            }
        }
        return players;
    }

    public boolean worldStateNext(UUID playerUuid) {
        var state = trackingByPlayer.get(playerUuid);

        if (state == null) {
            return false;
        }

        state.setWorldStateAutoPage(false);
        state.setWorldStatePage(state.worldStatePage() + 1);
        return true;
    }

    public boolean worldStatePrevious(UUID playerUuid) {
        var state = trackingByPlayer.get(playerUuid);

        if (state == null) {
            return false;
        }

        state.setWorldStateAutoPage(false);
        state.setWorldStatePage(state.worldStatePage() - 1);
        return true;
    }

    public boolean worldStatePage(UUID playerUuid, int page) {
        var state = trackingByPlayer.get(playerUuid);

        if (state == null) {
            return false;
        }

        state.setWorldStateAutoPage(false);
        state.setWorldStatePage(page);
        return true;
    }

    public boolean worldStateAuto(UUID playerUuid) {
        var state = trackingByPlayer.get(playerUuid);

        if (state == null) {
            return false;
        }

        state.setWorldStateAutoPage(true);
        return true;
    }

    public void clear(MinecraftServer server) {
        disableTrackedDiagnostics(server);
        trackingByPlayer.clear();
        diagnosticsEnabledEntityUuids.clear();
        tickCounter = 0;
    }

    @SuppressWarnings("unchecked")
    private void syncDiagnosticsEnabled(MinecraftServer server) {
        var currentlyTracked = new HashSet<UUID>();

        for (var entry : trackingByPlayer.entrySet()) {
            if (server.getPlayerList().getPlayer(entry.getKey()) == null) {
                continue;
            }

            currentlyTracked.addAll(entry.getValue().entityUuids());
        }

        for (var entityUuid : currentlyTracked) {
            // Looked up every pass, not skipped once the UUID is known: a mob that unloads and loads again is a new
            // object with a fresh agent whose diagnostics are off. Only the few tracked mobs are resolved.
            var entity = resolveEntity(server, entityUuid);
            if (!(entity instanceof LivingEntity livingEntity) || !(livingEntity instanceof GOAPUser<?> goapUser)) {
                continue;
            }

            var livingEntityAgent = ((GOAPUser<LivingEntity>) goapUser).blib$getGOAPAgentOrNull();
            if (livingEntityAgent == null) {
                continue;
            }

            var diagnostics = livingEntityAgent.getBackingAgent().getDebug().getDiagnostics();
            if (!diagnostics.isEnabled()) {
                diagnostics.setEnabled(true);
            }
            diagnosticsEnabledEntityUuids.add(entityUuid);
        }

        for (var iterator = diagnosticsEnabledEntityUuids.iterator(); iterator.hasNext();) {
            var entityUuid = iterator.next();
            if (currentlyTracked.contains(entityUuid)) {
                continue;
            }

            disableDiagnostics(server, entityUuid);
            iterator.remove();
        }
    }

    private void disableTrackedDiagnostics(MinecraftServer server) {
        for (var entityUuid : diagnosticsEnabledEntityUuids) {
            disableDiagnostics(server, entityUuid);
        }
    }

    @SuppressWarnings("unchecked")
    private static void disableDiagnostics(MinecraftServer server, UUID entityUuid) {
        var entity = resolveEntity(server, entityUuid);
        if (!(entity instanceof LivingEntity livingEntity) || !(livingEntity instanceof GOAPUser<?> goapUser)) {
            return;
        }

        var livingEntityAgent = ((GOAPUser<LivingEntity>) goapUser).blib$getGOAPAgentOrNull();
        if (livingEntityAgent == null) {
            return;
        }

        var diagnostics = livingEntityAgent.getBackingAgent().getDebug().getDiagnostics();
        diagnostics.setEnabled(false);
        diagnostics.clear();
    }

    private static @Nullable Entity resolveEntity(MinecraftServer server, UUID entityUuid) {
        for (var level : server.getAllLevels()) {
            var entity = level.getEntity(entityUuid);

            if (entity != null) {
                return entity;
            }
        }

        return null;
    }
}
