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

        // ⭐ Nov 4 - breaking a covered pipe or cable takes the facade cover off and leaves the pipe (returning false
        // cancels the break; Fabric resends the block to the client).
        net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.BEFORE.register(
            (level, player, pos, state, blockEntity) -> !com.blib.api.common.block.v1.facade.FacadeCover.tryBreakCover(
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

            // ⭐ Dec 1 - a plastic facade (or a disguise block) on ANOTHER mod's pipe or cable, before the pipe's own
            // right-click. Spectators never build.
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
