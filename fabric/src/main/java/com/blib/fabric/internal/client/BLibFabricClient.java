package com.blib.fabric.internal.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.rendering.v1.ColorProviderRegistry;
import org.jetbrains.annotations.ApiStatus;

import com.blib.fabric.internal.client.facade.FabricFacadeBakedModel;
import com.blib.fabric.internal.client.shader.BLibFabricShaders;
import com.blib.internal.client.BLibClient;
import com.blib.internal.client.facade.FacadeModels;
import com.blib.internal.client.territory.BLibClaimHud;
import com.blib.mod.common.command.BLibRenderProfilerCommands;

@ApiStatus.Internal
public class BLibFabricClient implements ClientModInitializer {

    /** Facade tints are registered once, at the first resource load (see onInitializeClient). */
    private static boolean facadeColorsRegistered;

    @Override
    public void onInitializeClient() {
        BLibClient.initialize();
        ClientTickEvents.END_CLIENT_TICK.register(client -> BLibClaimHud.tick());
        BLibFabricShaders.register();
        // Facade models: every FacadeBlock's state and item models become generated facade models at bake.
        // The plugin is re-initialised on each resource reload, so the facade table is rebuilt every time. The Fabric
        // model reads a facade's disguise through the renderer API. Tints register at the first resource load, when
        // every mod's blocks exist whatever order the mods initialised in.
        FacadeModels.setModelFactory(FabricFacadeBakedModel::new);
        FacadeModels.setCoveredModelFactory(com.blib.fabric.internal.client.facade.FabricFacadeCoveredBakedModel::new);
        FacadeModels.setColorAccess(new FacadeModels.ColorAccess() {

            @Override
            public net.minecraft.client.color.block.BlockColor get(net.minecraft.world.level.block.Block block) {
                return ColorProviderRegistry.BLOCK.get(block);
            }

            @Override
            public void put(net.minecraft.world.level.block.Block block, net.minecraft.client.color.block.BlockColor color) {
                ColorProviderRegistry.BLOCK.register(color, block);
            }
        });
        ModelLoadingPlugin.register(pluginContext -> {
            FacadeModels.beginBake();

            if (!facadeColorsRegistered) {
                facadeColorsRegistered = true;
                ColorProviderRegistry.BLOCK.register(FacadeModels.disguiseColor(), FacadeModels.facadeBlocks());
            }

            pluginContext.modifyModelAfterBake()
                .register((model, context) -> FacadeModels.wrap(context.topLevelId(), model));
        });
        ClientCommandRegistrationCallback.EVENT.register(
            (dispatcher, buildContext) -> dispatcher.register(
                ClientCommandManager.literal("blibclient")
                    .then(
                        BLibRenderProfilerCommands.build(
                            FabricClientCommandSource::sendFeedback
                        )
                    )
                    .then(
                        com.blib.mod.common.command.BLibGoapDebugCommands.build(
                            FabricClientCommandSource::sendFeedback
                        )
                    )
            )
        );
        // The GOAP debug viewer's path and target, through terrain; camera-relative like the other world overlays.
        net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents.AFTER_TRANSLUCENT.register(
            context -> com.blib.mod.client.render.goap.GOAPDebugClient.renderWorld(
                context.matrixStack(),
                context.camera().getPosition()
            )
        );
    }
}
