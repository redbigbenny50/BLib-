package com.blib.api.common.capture.v1;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Nov 30 - one set of rules for every way a player catches a mob: shackles, a capture chain, a capture cord, a lead.
 * <ul>
 * <li><b>Rules</b> say which mobs can't be caught right now, by which tool, and why. Each mod registers the rules for
 * its own mobs (avp_predator: only the shackles catch a yautja, at 15% health or under or while frozen solid; Hunters
 * and Champions never). Every capture tool asks {@link #allow} with its own id (see the TOOL constants) before it takes
 * hold.</li>
 * <li><b>Bindings</b> are the ways a mob can be held. Each tool registers its own, so a mod can free a mob from all of
 * them at once ({@link #breakOut}) without knowing which tools are installed. The lead is registered here.</li>
 * <li><b>The frozen note.</b> [stated] a yautja frozen solid can be caught at any health, but if it thaws above 15% it
 * breaks out. One caught before it froze stays caught. {@link #noteFrozen} records, at the moment of freezing, whether
 * it was already held.</li>
 * </ul>
 * A mob that is already held by anything may always be given another hold (a lead on a shackled yautja, say): it is
 * already caught, and the new hold only moves it.
 */
public final class CaptureRules {

    /** The vanilla lead. */
    public static final String TOOL_LEAD = "minecraft:lead";

    /** avp_alien's capture chain. */
    public static final String TOOL_CAPTURE_CHAIN = "avp_alien:capture_chain";

    /** avp_human's titanium capture cord. */
    public static final String TOOL_CAPTURE_CORD = "avp_human:titanium_capture_cord";

    /** avp_predator's veritanium shackles. */
    public static final String TOOL_SHACKLES = "avp_predator:veritanium_shackles";

    /**
     * A rule: the translation key of why this mob can't be caught right now with this tool (one of the TOOL ids, or
     * another mod's own), or null to allow it.
     */
    @FunctionalInterface
    public interface Rule {

        @Nullable
        String denial(Mob mob, String tool);
    }

    /** One way of holding a mob. Server side. */
    public interface Binding {

        boolean holds(Mob mob);

        /** Frees the mob. What the tool leaves behind (the lead, the cord, the shackles) drops at the mob. */
        void breakOut(Mob mob);
    }

    /** On a mob that was already held when it was frozen solid: it stays caught when it thaws. */
    public static final String HELD_WHEN_FROZEN_TAG = "blib.held_when_frozen";

    private static final List<Rule> RULES = new CopyOnWriteArrayList<>();

    private static final List<Binding> BINDINGS = new CopyOnWriteArrayList<>();

    static {
        // The vanilla lead. The lead item drops where the mob stands.
        registerBinding(new Binding() {

            @Override
            public boolean holds(Mob mob) {
                return mob.isLeashed();
            }

            @Override
            public void breakOut(Mob mob) {
                mob.dropLeash(true, true);
            }
        });
    }

    private CaptureRules() {}

    public static void register(Rule rule) {
        RULES.add(rule);
    }

    public static void registerBinding(Binding binding) {
        BINDINGS.add(binding);
    }

    /** Why this mob can't be caught right now with this tool, as a translation key; null when it can. */
    public static @Nullable String denial(Mob mob, String tool) {
        if (isBound(mob)) {
            return null;
        }

        for (var rule : RULES) {
            var key = rule.denial(mob, tool);

            if (key != null) {
                return key;
            }
        }

        return null;
    }

    /**
     * Whether {@code player} may catch {@code mob} now with this tool. When not, the reason is shown above their hotbar
     * and the caller should stop. ⚠ Always true on the client: health is synced but status effects on mobs are not, so
     * only the server can tell whether a mob is frozen. The server's answer is the one that counts.
     */
    public static boolean allow(Player player, Mob mob, String tool) {
        if (player.level().isClientSide) {
            return true;
        }

        var key = denial(mob, tool);

        if (key == null) {
            return true;
        }

        player.displayClientMessage(Component.translatable(key), true);
        return false;
    }

    /** {@return whether anything is holding this mob} Server side. */
    public static boolean isBound(Mob mob) {
        for (var binding : BINDINGS) {
            if (binding.holds(mob)) {
                return true;
            }
        }

        return false;
    }

    /** Frees the mob from everything holding it. Server side. */
    public static void breakOut(Mob mob) {
        if (mob.level().isClientSide) {
            return;
        }

        for (var binding : BINDINGS) {
            if (binding.holds(mob)) {
                binding.breakOut(mob);
            }
        }
    }

    /** Called when a mob is frozen solid: remembers whether it was already held. Server side. */
    public static void noteFrozen(LivingEntity entity) {
        if (entity.level().isClientSide) {
            return;
        }

        if (entity instanceof Mob mob && isBound(mob)) {
            entity.addTag(HELD_WHEN_FROZEN_TAG);
        } else {
            entity.removeTag(HELD_WHEN_FROZEN_TAG);
        }
    }

    /**
     * Called when a mob thaws. It breaks out of every hold when {@code breaksOut} is true, unless it was already held
     * when it froze. The note is cleared either way. Server side.
     */
    public static void onThawed(Mob mob, boolean breaksOut) {
        if (mob.level().isClientSide) {
            return;
        }

        var heldBefore = mob.getTags().contains(HELD_WHEN_FROZEN_TAG);

        mob.removeTag(HELD_WHEN_FROZEN_TAG);

        if (breaksOut && !heldBefore) {
            breakOut(mob);
        }
    }
}
