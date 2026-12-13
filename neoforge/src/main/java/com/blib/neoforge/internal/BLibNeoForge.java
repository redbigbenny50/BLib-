package com.blib.neoforge.internal;

import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.ApiStatus;

import com.blib.mod.BLib;
import com.blib.neoforge.internal.event.BLibNeoForgeTerritoryEvents;

@ApiStatus.Internal
@Mod(BLib.MOD_ID)
public class BLibNeoForge {

    public BLibNeoForge() {
        BLib.initialize();
        NeoForge.EVENT_BUS.addListener(BLibNeoForgeTerritoryEvents::onBlockInteract);
        NeoForge.EVENT_BUS.addListener(BLibNeoForgeTerritoryEvents::onEntityInteract);
        NeoForge.EVENT_BUS.addListener(BLibNeoForgeTerritoryEvents::onEntityAttack);
        NeoForge.EVENT_BUS.addListener(BLibNeoForgeTerritoryEvents::onMobGriefing);
        // Breaking a covered pipe or cable takes the facade cover off and leaves the pipe. LOWEST, and only
        // when nothing has cancelled the break, so claim and protection mods always decide first.
        NeoForge.EVENT_BUS.addListener(
            net.neoforged.bus.api.EventPriority.LOWEST,
            (net.neoforged.neoforge.event.level.BlockEvent.BreakEvent event) -> {
                // A real player breaking it, not a machine's fake player asking permission (quarries, miners, AE2
                // planes): cancelling for them popped covers off every pipe in a machine's area and told it "no".
                if (
                    !event.isCanceled()
                        && !(event.getPlayer() instanceof net.neoforged.neoforge.common.util.FakePlayer)
                        && event.getLevel() instanceof net.minecraft.world.level.Level level
                        && com.blib.api.common.block.v1.facade.FacadeCover.tryBreakCover(
                            level,
                            event.getPos(),
                            event.getState(),
                            event.getPlayer()
                        )
                ) {
                    event.setCanceled(true);
                }
            }
        );
        // Right-clicking another mod's pipe or cable with a plastic facade puts a cover on it (and a block
        // disguises it). This runs before the pipe's own right-click, which would otherwise swallow the click. LOWEST,
        // and only when nothing has cancelled it, so claim and protection mods decide first.
        NeoForge.EVENT_BUS.addListener(
            net.neoforged.bus.api.EventPriority.LOWEST,
            (net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event) -> {
                if (event.isCanceled()) {
                    return;
                }

                var result = com.blib.api.common.block.v1.facade.ExternalFacadeCovers.onUse(
                    event.getEntity(),
                    event.getLevel(),
                    event.getHand(),
                    event.getHitVec()
                );

                if (result != null) {
                    event.setCanceled(true);
                    event.setCancellationResult(result);
                }
            }
        );
    }
}
