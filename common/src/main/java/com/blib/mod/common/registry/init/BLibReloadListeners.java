package com.blib.mod.common.registry.init;

import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import com.blib.api.BLibAPI;
import com.blib.api.common.mod.v1.model.DistributionEnvironmentType;
import com.blib.api.common.registry.v1.impl.BLibReloadListenerRegistry;
import com.blib.internal.client.animation.cache.AzBakedAnimationCache;
import com.blib.internal.client.dismemberment.LimbVisualsLoader;
import com.blib.internal.client.model.AzBakedModelCache;
import com.blib.internal.client.render.item.config.BLibItemRendererConfigLoader;
import com.blib.internal.common.dismemberment.LimbDefinitionDataLoader;
import com.blib.internal.common.dismemberment.LimbHitboxSettingsLoader;
import com.blib.mod.BLib;

public class BLibReloadListeners {

    private static final BLibReloadListenerRegistry REGISTRY = BLib.MOD.registries().createReloadListenerRegistry();

    public static void initialize() {
        REGISTRY.register("azurelib_cache", BLibReloadListeners::reload, PackType.CLIENT_RESOURCES);
        REGISTRY.register("blib_limbs", new LimbDefinitionDataLoader(), PackType.SERVER_DATA);
        REGISTRY.register("blib_hitboxes", new LimbHitboxSettingsLoader(), PackType.SERVER_DATA);
        REGISTRY.register("blib_blood", new com.blib.mod.common.blood.BloodTypeLoader(), PackType.SERVER_DATA);
        // Client only: the visuals registry has no server counterpart, and registering it on a dedicated server would
        // load client-only classes at mod init.
        if (BLibAPI.getDistributionType() == DistributionEnvironmentType.CLIENT) {
            REGISTRY.register("blib_limb_visuals", new LimbVisualsLoader(), PackType.CLIENT_RESOURCES);
            REGISTRY.register("blib_item_renderers", new BLibItemRendererConfigLoader(), PackType.CLIENT_RESOURCES);
            // Blood stain layout and weapon blood masks are read from the resource packs; reload them with the packs.
            REGISTRY.register(
                "blib_blood_sprites",
                (net.minecraft.server.packs.resources.ResourceManagerReloadListener) manager -> com.blib.mod.client.blood.BloodSprites
                    .reloaded(),
                PackType.CLIENT_RESOURCES
            );
        }
    }

    private static CompletableFuture<Void> reload(
        PreparableReloadListener.PreparationBarrier stage,
        ResourceManager resourceManager,
        ProfilerFiller preparationsProfiler,
        ProfilerFiller reloadProfiler,
        Executor backgroundExecutor,
        Executor gameExecutor
    ) {
        var animations = AzBakedAnimationCache.getInstance().loadAnimations(backgroundExecutor, resourceManager);
        var models = AzBakedModelCache.getInstance().loadModels(backgroundExecutor, resourceManager);

        return CompletableFuture.allOf(animations, models)
            .thenCompose(stage::wait)
            .thenAcceptAsync(ignored -> {
                AzBakedAnimationCache.getInstance().apply(animations.join());
                AzBakedModelCache.getInstance().apply(models.join());
            }, gameExecutor);
    }
}
