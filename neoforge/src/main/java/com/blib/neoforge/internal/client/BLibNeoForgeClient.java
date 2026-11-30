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
        // Nov 30 - [stated] "have configurator and other config mods bring up this screen": the mod list's Config
        // button (and Configured, which reads the same hook) opens the settings screen on this module's page.
        container.registerExtensionPoint(
            net.neoforged.neoforge.client.gui.IConfigScreenFactory.class,
            (ignoredContainer, parent) -> com.blib.api.client.settings.v1.SettingsScreen.forConfigButton("blib", parent)
        );
        NeoForge.EVENT_BUS.<ClientTickEvent.Post>addListener(event -> BLibClaimHud.tick());
        BLibNeoForgeShaders.register(modEventBus);
        // ⭐ Nov 4 - facade models: every FacadeBlock's state and item models become generated facade models at bake.
        // ModifyBakingResult fires on each resource reload, so the facade table is rebuilt every time. The NeoForge
        // model reads a facade's disguise through model data; disguised facades take their disguise's tint.
        FacadeModels.setModelFactory(NeoForgeFacadeBakedModel::new);
        FacadeModels.setCoveredModelFactory(com.blib.neoforge.internal.client.facade.NeoForgeFacadeCoveredBakedModel::new);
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
                )
        );
    }
}
