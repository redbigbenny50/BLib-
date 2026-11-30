package com.blib.fabric.internal.data.lang.en_us.provider;

import net.fabricmc.fabric.api.datagen.v1.provider.FabricLanguageProvider;
import org.jetbrains.annotations.ApiStatus;

import java.util.function.Consumer;

/** Nov 26 - en_us strings for advanced blood (its game rule and sound subtitles) and for severed limb names. */
@ApiStatus.Internal
public final class EnUsBloodProvider {

    public static final Consumer<FabricLanguageProvider.TranslationBuilder> CONSUMER = builder -> {
        builder.add("gamerule.advancedBlood", "Advanced blood");
        builder.add(
            "gamerule.advancedBlood.description",
            "Hits spray blood that stains, runs, pools and dries; wounded mobs leave trails, weapons and footprints get bloody"
        );
        builder.add("subtitles.blib.blood.splat", "Blood spatters");
        builder.add("subtitles.blib.blood.drip", "Blood drips");
        builder.add("subtitles.blib.blood.step", "Bloody footsteps squelch");

        // Nov 26 - severed limbs had no name at all.
        builder.add("entity.blib.dismembered_limb", "Severed Limb");
        builder.add("entity.blib.dismembered_limb.of", "Severed %1$s %2$s");
        builder.add("limb.blib.limb", "Limb");
        builder.add("limb.blib.head", "Head");
        builder.add("limb.blib.tail", "Tail");
        builder.add("limb.blib.arm", "Arm");
        builder.add("limb.blib.left_arm", "Left Arm");
        builder.add("limb.blib.right_arm", "Right Arm");
        builder.add("limb.blib.leg", "Leg");
        builder.add("limb.blib.left_leg", "Left Leg");
        builder.add("limb.blib.right_leg", "Right Leg");
        // Nov 26 - game rules and a test mob that had no name and showed as raw keys.
        builder.add("entity.blib.test_goap_mob", "Test GOAP Mob");
        builder.add("gamerule.blibTerritoryBuildProtection", "Territory build protection");
        builder.add(
            "gamerule.blibTerritoryBuildProtection.description",
            "Stops players building or breaking in land claimed by another faction"
        );
        builder.add("gamerule.blibClaimMapOverlay", "Claims on the map");
        builder.add("gamerule.blibClaimMapOverlay.description", "Shows claimed territory on the map");
        builder.add("gamerule.blibClaimHudMessages", "Claim messages");
        builder.add("gamerule.blibClaimHudMessages.description", "Shows a message when a player enters or leaves claimed territory");
        builder.add("gamerule.blibGoapSensingOptimizations", "Mob AI: faster sensing");
        builder.add(
            "gamerule.blibGoapSensingOptimizations.description",
            "Performance. Mobs reuse what they sensed this tick instead of sensing again. Leave on"
        );
        builder.add("gamerule.blibGoapFinishGuarantee", "Mob AI: always clean up actions");
        builder.add(
            "gamerule.blibGoapFinishGuarantee.description",
            "Fix. A mob's action always cleans up, even when it is cut short. Leave on"
        );
        builder.add("gamerule.blibGoapErrorIsolation", "Mob AI: contain errors");
        builder.add(
            "gamerule.blibGoapErrorIsolation.description",
            "Safety. An error in one mob's AI is logged and contained instead of crashing the server. Leave on"
        );
        builder.add("gamerule.blibSenseCacheFixes", "Mob AI: sense cache fixes");
        builder.add("gamerule.blibSenseCacheFixes.description", "Fix. Mobs see up-to-date items and entities around them. Leave on");
        builder.add("gamerule.blibPathPartialBackoff", "Pathfinding: rest when out of reach");
        builder.add(
            "gamerule.blibPathPartialBackoff.description",
            "Performance. A mob that cannot reach its target waits before searching again. Leave on"
        );
        builder.add("gamerule.blibMoveToPosResultFix", "Pathfinding: honest arrival");
        builder.add(
            "gamerule.blibMoveToPosResultFix.description",
            "Fix. A mob that found no path no longer counts as having arrived. Leave on"
        );
        builder.add("gamerule.blibPathChaseBudget", "Pathfinding: chase budget");
        builder.add(
            "gamerule.blibPathChaseBudget.description",
            "Performance. Mobs chasing a far-off moving target re-plan less often. Leave on"
        );
        builder.add("gamerule.blibWanderFailurePause", "Pathfinding: pause after failed wander");
        builder.add(
            "gamerule.blibWanderFailurePause.description",
            "Performance. A mob that found nowhere to wander waits two seconds before trying again. Leave on"
        );
        builder.add("gamerule.blibPathCacheReuse", "Pathfinding: reuse lookups");
        builder.add(
            "gamerule.blibPathCacheReuse.description",
            "Performance. Mobs keep block lookups between searches while nothing nearby changed. Leave on"
        );
        builder.add("gamerule.blibPathFailedSearchCap", "Pathfinding: cap repeated failures");
        builder.add(
            "gamerule.blibPathFailedSearchCap.description",
            "Performance. Repeated searches to an unreachable target get a smaller budget each time. Leave on"
        );
    };

    private EnUsBloodProvider() {}
}
