package com.blib.internal.client.territory;

import org.jetbrains.annotations.ApiStatus;

import com.blib.internal.client.faction.ClientFactionCache;
import com.blib.internal.client.territory.compat.XaeroWorldMapCompat;

@ApiStatus.Internal
public final class BLibClaimHud {

    /**
     * Client-side switches written by the settings sync. The "Entering/Leaving X territory" notices themselves are
     * decided server-side in ClaimAwarenessTracker (it knows relationships and who can see you) and shown by
     * BLibClientListener.handleClaimHudEvent; this class only holds the switches and the map refreshes.
     */
    private static volatile boolean claimMapOverlayEnabled = true;

    private static volatile boolean claimHudMessagesEnabled = true;

    private static boolean lastBlinkPhase = XaeroWorldMapCompat.contestedBlinkPhase();

    public static boolean isClaimMapOverlayEnabled() {
        return claimMapOverlayEnabled;
    }

    public static void setClaimMapOverlayEnabled(boolean enabled) {
        if (claimMapOverlayEnabled != enabled) {
            claimMapOverlayEnabled = enabled;
            XaeroWorldMapCompat.invalidateAll();
        }
    }

    public static boolean isClaimHudMessagesEnabled() {
        return claimHudMessagesEnabled;
    }

    public static void setClaimHudMessagesEnabled(boolean enabled) {
        claimHudMessagesEnabled = enabled;
    }

    /** The connection seen last tick; it going null means the player left the world or server. */
    private static Object lastConnection;

    public static void tick() {
        resetIfConnectionChanged();
        refreshContestedBlink();
        refreshClaimVisibility();
    }

    /** The difficulty the overlay was last drawn for. Claim visibility rules commonly turn on it. */
    private static net.minecraft.world.Difficulty lastDifficulty;

    /**
     * Redraws the map when claim visibility may have changed: the world's difficulty changed (avp_alien hides hive
     * claims on peaceful), or a rule asked through
     * {@link com.blib.api.common.territory.v1.BLibClaimVisibility#invalidate()}.
     */
    private static void refreshClaimVisibility() {
        var level = net.minecraft.client.Minecraft.getInstance().level;
        var difficulty = level == null ? null : level.getDifficulty();
        var changed = difficulty != lastDifficulty;
        lastDifficulty = difficulty;

        if ((com.blib.api.common.territory.v1.BLibClaimVisibility.consumeInvalidation() || changed) && XaeroWorldMapCompat.isLoaded()) {
            XaeroWorldMapCompat.invalidateAll();
        }
    }

    /**
     * Drops the old server's claims, factions and HUD switches once the player leaves it. The server only ever sends
     * claims near the player, so without this the last server's claims would show on the next world's map.
     * <p>
     * Runs every client tick and also before each claim or faction packet is stored, so a switch straight to another
     * server (a proxy transfer) clears the old data before the new server's first packet lands, never after it.
     */
    public static void resetIfConnectionChanged() {
        var connection = net.minecraft.client.Minecraft.getInstance().getConnection();

        if (connection == lastConnection) {
            return;
        }

        var left = lastConnection != null;
        lastConnection = connection;

        if (!left) {
            return;
        }

        ClientTerritoryCache.INSTANCE.clear();
        ClientFactionCache.INSTANCE.clear();
        claimMapOverlayEnabled = true;
        claimHudMessagesEnabled = true;

        if (XaeroWorldMapCompat.isLoaded()) {
            XaeroWorldMapCompat.invalidateAll();
        }
    }

    private static void refreshContestedBlink() {
        var blinkPhase = XaeroWorldMapCompat.contestedBlinkPhase();
        if (blinkPhase == lastBlinkPhase) {
            return;
        }
        lastBlinkPhase = blinkPhase;

        if (!XaeroWorldMapCompat.isLoaded()) {
            return;
        }

        // Only the regions with a contested claim need redrawing for the blink, not the whole map, and the overlay
        // textures stay cached.
        var regions = ClientTerritoryCache.INSTANCE.contestedRegions();

        for (var iterator = regions.iterator(); iterator.hasNext();) {
            var region = iterator.nextLong();
            XaeroWorldMapCompat.invalidateChunk(
                net.minecraft.world.level.ChunkPos.getX(region) << 5,
                net.minecraft.world.level.ChunkPos.getZ(region) << 5
            );
        }
    }

    private static String factionName(net.minecraft.resources.ResourceLocation factionId) {
        var metadata = ClientFactionCache.INSTANCE.get(factionId);

        return metadata == null ? factionId.toString() : metadata.name();
    }

    private BLibClaimHud() {
        throw new UnsupportedOperationException();
    }
}
