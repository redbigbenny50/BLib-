package com.blib.api.common.territory.v1;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.ApiStatus;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiPredicate;

/**
 * Nov 9 - whether a faction's claims are shown to players: on the map overlay and in the claim HUD messages.
 * <p>
 * Consumers register predicates; ALL must agree a claim is visible, and a single false hides it. With nothing
 * registered every claim shows, which is the old behaviour. A hidden claim is DORMANT: it is not drawn on the map, the
 * claim HUD does not announce it, and a contest involving it does not progress (its power is not compared). The claim
 * itself, and everything else that reads territory server-side, is untouched.
 * <p>
 * The first user is avp_alien, which hides hive claims while the world is on peaceful ([stated] "the claims disappear
 * from the map so they are hidden but once difficulty is updated to not peaceful they reappear"). BLib redraws the map
 * by itself when the world's difficulty changes; a consumer whose condition changes for any other reason calls
 * {@link #invalidate()}.
 */
public final class BLibClaimVisibility {

    private static final List<BiPredicate<Level, ResourceLocation>> PREDICATES = new CopyOnWriteArrayList<>();

    private static volatile boolean invalidated;

    private BLibClaimVisibility() {
        throw new UnsupportedOperationException();
    }

    /**
     * Adds a rule. It is asked on the client (map overlay) and on the server (HUD messages), so it must work on both.
     *
     * @param predicate given the level being viewed and a claim's faction id, true if the claim may be shown
     */
    public static void register(BiPredicate<Level, ResourceLocation> predicate) {
        PREDICATES.add(predicate);
        invalidated = true;
    }

    /**
     * Whether this faction's claims may be shown in this level.
     *
     * @param level     the level being viewed; null means no level is known and every claim shows
     * @param factionId the claiming faction
     * @return true unless some registered rule hides it
     */
    public static boolean isVisible(Level level, ResourceLocation factionId) {
        if (level == null) {
            return true;
        }

        for (var predicate : PREDICATES) {
            if (!predicate.test(level, factionId)) {
                return false;
            }
        }

        return true;
    }

    /** Asks the map overlay to redraw, for a rule whose answer changed for a reason other than difficulty. */
    public static void invalidate() {
        invalidated = true;
    }

    /**
     * Reads and clears the redraw request.
     *
     * @return true if a redraw was asked for since the last call
     */
    @ApiStatus.Internal
    public static boolean consumeInvalidation() {
        var was = invalidated;
        invalidated = false;
        return was;
    }
}
