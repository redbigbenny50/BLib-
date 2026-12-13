package com.blib.neoforge.internal.client;

import net.minecraft.commands.Commands;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.ApiStatus;

import com.blib.internal.client.BLibClient;
import com.blib.internal.client.facade.FacadeModels;
import com.blib.internal.client.territory.BLibClaimHud;
import com.blib.mod.BLib;
import com.blib.mod.common.command.BLibRenderProfilerCommands;
import com.blib.neoforge.internal.client.facade.NeoForgeFacadeBakedModel;
import com.blib.neoforge.internal.client.shader.BLibNeoForgeShaders;

@ApiStatus.Internal
@Mod(value = BLib.MOD_ID, dist = Dist.CLIENT)
public class BLibNeoForgeClient {

    public BLibNeoForgeClient(IEventBus modEventBus, net.neoforged.fml.ModContainer container) {
        BLibClient.initialize();
        // The mod list's Config button (and Configured, which reads the same hook) opens the settings screen on this
        // module's page.
        container.registerExtensionPoint(
            net.neoforged.neoforge.client.gui.IConfigScreenFactory.class,
            (ignoredContainer, parent) -> com.blib.api.client.settings.v1.SettingsScreen.forConfigButton("blib", parent)
        );
        NeoForge.EVENT_BUS.<ClientTickEvent.Post>addListener(event -> BLibClaimHud.tick());
        BLibNeoForgeShaders.register(modEventBus);
        // Facade models: every FacadeBlock's state and item models become generated facade models at bake.
        // ModifyBakingResult fires on each resource reload, so the facade table is rebuilt every time. The NeoForge
        // model reads a facade's disguise through model data; disguised facades take their disguise's tint.
        FacadeModels.setModelFactory(NeoForgeFacadeBakedModel::new);
        FacadeModels.setCoveredModelFactory(com.blib.neoforge.internal.client.facade.NeoForgeFacadeCoveredBakedModel::new);
        FacadeModels.setColorAccess(new FacadeModels.ColorAccess() {

            private java.util.Map<net.minecraft.world.level.block.Block, net.minecraft.client.color.block.BlockColor> table() {
                return ((com.blib.neoforge.internal.mixin.MixinBlockColors_Accessor) net.minecraft.client.Minecraft.getInstance()
                    .getBlockColors())
                    .blib$getBlockColors();
            }

            @Override
            public net.minecraft.client.color.block.BlockColor get(net.minecraft.world.level.block.Block block) {
                return table().get(block);
            }

            // Through register, not a direct put: Sodium keeps its own copy of the table, filled only by register.
            @Override
            public void put(net.minecraft.world.level.block.Block block, net.minecraft.client.color.block.BlockColor color) {
                net.minecraft.client.Minecraft.getInstance().getBlockColors().register(color, block);
            }
        });
        modEventBus.<ModelEvent.ModifyBakingResult>addListener(event -> {
            FacadeModels.beginBake();
            event.getModels().replaceAll(FacadeModels::wrap);
        });
        modEventBus.<RegisterColorHandlersEvent.Block>addListener(
            event -> event.register(FacadeModels.disguiseColor(), FacadeModels.facadeBlocks())
        );
        NeoForge.EVENT_BUS.<RegisterClientCommandsEvent>addListener(
            event -> event.getDispatcher()
                .register(
                    Commands.literal("blibclient")
                        .then(
                            BLibRenderProfilerCommands.build(
                                (source, message) -> source.sendSuccess(() -> message, false)
                            )
                        )
                        .then(
                            com.blib.mod.common.command.BLibGoapDebugCommands.build(
                                (source, message) -> source.sendSuccess(() -> message, false)
                            )
                        )
                )
        );
        // The GOAP debug viewer's path and target, through terrain.
        NeoForge.EVENT_BUS.<net.neoforged.neoforge.client.event.RenderLevelStageEvent>addListener(event -> {
            if (event.getStage() == net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
                com.blib.mod.client.render.goap.GOAPDebugClient.renderWorld(
                    event.getPoseStack(),
                    event.getCamera().getPosition()
                );
            }
        });
    }
}
