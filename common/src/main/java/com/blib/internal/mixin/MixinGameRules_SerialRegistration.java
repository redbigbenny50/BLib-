package com.blib.internal.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.GameRules;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Game rule registration one at a time. NeoForge builds mods in parallel, and mods register their game rules then; the
 * rule table is a plain TreeMap, so two at once (or one while another mod walks the table) could corrupt it or throw at
 * start-up. Every registration and every walk of the table now holds the {@code GameRules.class} monitor, the one the
 * AVP mods already lock for their shared rules. Re-entrant, so nested use is fine.
 */
@Mixin(GameRules.class)
public abstract class MixinGameRules_SerialRegistration {

    @WrapMethod(method = "register")
    private static <T extends GameRules.Value<T>> GameRules.Key<T> blib$registerSerially(
        String name,
        GameRules.Category category,
        GameRules.Type<T> type,
        Operation<GameRules.Key<T>> original
    ) {
        synchronized (GameRules.class) {
            return original.call(name, category, type);
        }
    }

    @WrapMethod(method = "visitGameRuleTypes")
    private static void blib$visitSerially(GameRules.GameRuleTypeVisitor visitor, Operation<Void> original) {
        synchronized (GameRules.class) {
            original.call(visitor);
        }
    }
}
