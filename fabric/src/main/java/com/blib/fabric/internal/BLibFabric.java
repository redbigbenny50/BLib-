package com.blib.fabric.internal;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import com.blib.azurelib.fabric.FabricAzureLibMod;
import com.blib.mod.BLib;

public class BLibFabric implements ModInitializer {

    @Override
    public void onInitialize() {
        FabricAzureLibMod.onInitialize();
        BLib.initialize();

        // Breaking a covered pipe or cable takes the facade cover off and leaves the pipe (returning false
        // cancels the break; Fabric resends the block to the client).
        // In a phase after the default one, as NeoForge's LOWEST: another mod's claim protection (registered later, in
        // the default phase) refuses first. In the default phase BLib, starting early, took covers off inside other
        // mods' protected claims.
        var afterProtection = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("blib", "after_protection");
        net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.BEFORE.addPhaseOrdering(
            net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE,
            afterProtection
        );
        UseBlockCallback.EVENT.addPhaseOrdering(net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE, afterProtection);
        net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.BEFORE.register(
            afterProtection,
            // A real player breaking it, not a machine's fake player asking permission (quarries, miners,
            // deployers): as on NeoForge, cancelling for them popped covers off every pipe in a machine's area.
            (level, player, pos, state, blockEntity) -> player instanceof net.fabricmc.fabric.api.entity.FakePlayer
                || !com.blib.api.common.block.v1.facade.FacadeCover.tryBreakCover(
                    level,
                    pos,
                    state,
                    player
                )
        );
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (!BLib.checkBlockInteractProtection(level, player, hitResult.getBlockPos())) {
                return InteractionResult.FAIL;
            }

            return InteractionResult.PASS;
        });

        UseBlockCallback.EVENT.register(afterProtection, (player, level, hand, hitResult) -> {
            // A plastic facade (or a disguise block) on another mod's pipe or cable, before the pipe's own
            // right-click, and after every protection listener. Spectators never build.
            if (!player.isSpectator()) {
                var cover = com.blib.api.common.block.v1.facade.ExternalFacadeCovers.onUse(player, level, hand, hitResult);

                if (cover != null) {
                    return cover;
                }
            }

            return InteractionResult.PASS;
        });

        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (!BLib.checkEntityInteractProtection(level, player, entity.blockPosition())) {
                return InteractionResult.FAIL;
            }

            return InteractionResult.PASS;
        });

        AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (entity instanceof Player) {
                if (!BLib.checkPvpProtection(level, entity.blockPosition())) {
                    return InteractionResult.FAIL;
                }
            } else if (!(entity instanceof LivingEntity)) {
                if (!BLib.checkNonLivingEntityAttackProtection(level, player, entity.blockPosition())) {
                    return InteractionResult.FAIL;
                }
            }

            return InteractionResult.PASS;
        });
    }
}
