package com.blib.api.common.blood.v1;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Nov 26 - one kind of blood for the advanced blood system (the {@code advancedBlood} game rule). Loaded from data
 * packs at {@code data/<namespace>/blib_blood/<name>.json}; the file's id is the type's id. Example:
 *
 * <pre>
 * {
 *   "color": "#9C9A08",          fresh colour
 *   "dried": "#3E3D0C",          what it dries (or, for acid, burns) to; defaults to a darker fresh colour
 *   "amount": 1.0,               scales how much a hit throws
 *   "bleeds": true,              false = this mob never bleeds (skeletons, golems)
 *   "flows": true,               runs down walls and drips from ceilings
 *   "glow": false,               drawn at full brightness, in the dark too
 *   "acid": false,               hisses and smokes where it lands and burns in instead of drying
 *   "particle": "avp_alien:acid",  a particle fresh stains give off now and then (optional)
 *   "dry_seconds": 0,            0 = the player's own setting
 *   "priority": 0,               when two types claim the same mob through tags, the higher one wins
 *   "damage_look": "blood",      how a hurt mob looks: "blood" (splatter), "cracks" (shell splits) or "none"
 *   "entities": ["avp_alien:drone", "#avp_alien:normal_aliens"]
 * }
 * </pre>
 *
 * A mob named by its id always beats one matched through a tag. Mobs nobody claims bleed {@code blib:red}.
 * <p>
 * Dec 4 - a type with {@code "bleeds": false} that still names a {@code "color"} is a dry body (bone): it never stains,
 * pools or drips, but effects that throw chips off a hit (avp_human's gunshots) throw them in that colour. With no
 * colour it gives off nothing of its own.
 * </p>
 */
public record BloodType(
    ResourceLocation id,
    int color,
    int dried,
    float amount,
    boolean bleeds,
    boolean flows,
    boolean glow,
    boolean acid,
    @Nullable ResourceLocation particle,
    int drySeconds,
    int priority,
    List<String> entities,
    DamageLook damageLook
) {

    /**
     * Nov 30 - how a hurt mob of this blood type looks. The more health it has lost, the more of it is covered, in four
     * steps; it clears again as it heals.
     */
    public enum DamageLook {

        /** Blood splatter over the body: for flesh. */
        BLOOD,
        /** Cracks in the shell with the blood showing through: for xenomorphs, insects, spiders, crabs. */
        CRACKS,
        /** Nothing on the body: for golems, slimes and the like. */
        NONE;

        public static DamageLook parse(String text) {
            return switch (text.trim().toLowerCase(java.util.Locale.ROOT)) {
                case "cracks", "crack", "shell" -> CRACKS;
                case "none", "off" -> NONE;
                default -> BLOOD;
            };
        }
    }

    public static final ResourceLocation RED_ID = ResourceLocation.fromNamespaceAndPath("blib", "red");

    /** What a mob nobody claims bleeds - also used if the data pack's own red file is missing. */
    public static final BloodType RED = new BloodType(
        RED_ID,
        0x8E1111,
        0x4E140E,
        1.0F,
        true,
        true,
        false,
        false,
        null,
        0,
        Integer.MIN_VALUE,
        List.of(),
        DamageLook.BLOOD
    );

    public int flags() {
        return (bleeds ? 1 : 0) | (flows ? 2 : 0) | (glow ? 4 : 0) | (acid ? 8 : 0) | damageLook.ordinal() << 4;
    }

    public static BloodType fromFlags(
        ResourceLocation id,
        int color,
        int dried,
        float amount,
        int flags,
        @Nullable ResourceLocation particle,
        int drySeconds,
        int priority,
        List<String> entities
    ) {
        return new BloodType(
            id,
            color,
            dried,
            amount,
            (flags & 1) != 0,
            (flags & 2) != 0,
            (flags & 4) != 0,
            (flags & 8) != 0,
            particle,
            drySeconds,
            priority,
            entities,
            DamageLook.values()[Math.min((flags >> 4) & 3, DamageLook.values().length - 1)]
        );
    }
}
