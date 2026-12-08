package com.blib.api.common.blood.v1;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * One blood type for the advanced blood system ({@code advancedBlood} game rule), loaded from
 * {@code data/<namespace>/blib_blood/<name>.json}. Fields: color, dried, amount, bleeds, flows, glow, acid, particle,
 * dry_seconds (0 = player setting), priority (higher wins tag conflicts), damage_look (blood, cracks or none) and
 * entities. A mob named by id beats a tag match; unclaimed mobs bleed {@code blib:red}. {@code "bleeds": false} with a
 * colour is a dry body: no stains, but hit chips use that colour.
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
     * How a hurt mob of this blood type looks. The more health it has lost, the more of it is covered, in four steps;
     * it clears again as it heals.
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
