package com.blib.neoforge.internal.service.impl;

import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLLoader;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

import com.blib.api.common.mod.v1.model.DistributionEnvironmentType;
import com.blib.api.common.mod.v1.model.ReleaseEnvironmentType;
import com.blib.api.common.mod.v1.model.Version;
import com.blib.api.common.mod.v1.model.loader.ModLoaderType;
import com.blib.internal.service.BLibModLoaderService;

@ApiStatus.Internal
public class BLibNeoForgeModLoaderServiceImpl implements BLibModLoaderService {

    @Override
    public Path getGameDirectory() {
        return FMLLoader.getGamePath();
    }

    @Override
    public ModLoaderType getModLoaderType() {
        return ModLoaderType.NEOFORGE;
    }

    @Override
    public boolean isModLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }

    @Override
    public DistributionEnvironmentType getDistributionEnvironmentType() {
        return switch (FMLLoader.getDist()) {
            case CLIENT -> DistributionEnvironmentType.CLIENT;
            case DEDICATED_SERVER -> DistributionEnvironmentType.DEDICATED_SERVER;
        };
    }

    @Override
    public ReleaseEnvironmentType getReleaseEnvironmentType() {
        return !FMLLoader.isProduction()
            ? ReleaseEnvironmentType.DEVELOPMENT
            : ReleaseEnvironmentType.PRODUCTION;
    }

    @Override
    public @Nullable Version getModVersion(String modId) {
        // ModList.get() is null until NeoForge has built the mod list, after Minecraft.<init> begins. Early queries
        // (e.g. the MainTarget MRT mixin touching BLib.LOGGER) must fail soft rather than NPE. Callers treat a null
        // Version as unknown; BLibMod#version retries on later calls.
        var modList = ModList.get();

        if (modList == null) {
            return null;
        }

        return modList
            .getModContainerById(modId)
            .map(mod -> mod.getModInfo().getVersion().toString())
            .map(BLibNeoForgeModLoaderServiceImpl::parseOrNull)
            .orElse(null);
    }

    /**
     * Never lets a foreign version string throw: null means unknown, and every caller is written against that. A mod
     * versioning itself in a way {@link Version} cannot read must degrade to unknown, not crash the game during mod
     * construction (an earlier build crashed on startup with Iris and Sodium installed for this reason).
     */
    private static @Nullable Version parseOrNull(String raw) {
        try {
            return Version.parse(raw);
        } catch (RuntimeException exception) {
            return null;
        }
    }

}
