package com.blib.internal.common.storage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.ApiStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

import com.blib.api.common.storage.v1.DataStore;

@ApiStatus.Internal
final class DataStoreIO {

    private static final Logger LOGGER = LoggerFactory.getLogger(DataStoreIO.class);

    private static final String BLIB_DATA_FOLDER = "blib";

    private static final String DATA_STORAGE_FOLDER = "data_storage";

    private DataStoreIO() {
        throw new UnsupportedOperationException();
    }

    static Path getBlibDataPath(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve(BLIB_DATA_FOLDER).resolve(DATA_STORAGE_FOLDER);
    }

    /**
     * Gets the dimension folder name for a level (e.g. {@code minecraft_overworld}).
     */
    static String getDimensionFolder(ServerLevel level) {
        var dimensionId = level.dimension().location();
        return dimensionId.getNamespace() + "_" + dimensionId.getPath();
    }

    static void loadStoreFromFile(Path path, DataStore store, ResourceLocation id) {
        var tag = SafeNbtIo.read(path, "data store '" + id + "'");
        store.load(tag);
    }

    static boolean saveStoreToFile(Path path, DataStore store) {
        var tag = new CompoundTag();
        store.save(tag);
        return SafeNbtIo.write(path, tag, "data store");
    }
}
