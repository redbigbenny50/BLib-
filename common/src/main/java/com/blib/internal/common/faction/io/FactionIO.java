package com.blib.internal.common.faction.io;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.ApiStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

import com.blib.internal.common.storage.SafeNbtIo;

@ApiStatus.Internal
public final class FactionIO {

    private static final Logger LOGGER = LoggerFactory.getLogger(FactionIO.class);

    private static final String BLIB_DATA_FOLDER = "blib";

    private static final String DATA_STORAGE_FOLDER = "data_storage";

    private static final String GLOBAL_FOLDER = "global";

    private static final String MEMBERSHIPS_FOLDER = "faction_memberships";

    private static final String DATA_FOLDER = "faction_data";

    private static final String RELATIONSHIPS_FILE = "faction_relationships.nbt";

    private FactionIO() {
        throw new UnsupportedOperationException();
    }

    public static Path getBlibDataPath(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve(BLIB_DATA_FOLDER).resolve(DATA_STORAGE_FOLDER);
    }

    public static Path getMembershipShardPath(MinecraftServer server, int shardIndex) {
        return getMembershipDirectory(server).resolve(MEMBERSHIPS_FOLDER + "_" + shardIndex + ".nbt");
    }

    public static Path getRelationshipsPath(MinecraftServer server) {
        return getBlibDataPath(server)
            .resolve(BLIB_DATA_FOLDER)
            .resolve(GLOBAL_FOLDER)
            .resolve(RELATIONSHIPS_FILE);
    }

    public static Path getDataShardPath(MinecraftServer server, String namespace, int shardIndex) {
        return getDataDirectory(server, namespace).resolve(DATA_FOLDER + "_" + shardIndex + ".nbt");
    }

    public static Path getMembershipDirectory(MinecraftServer server) {
        return getBlibDataPath(server)
            .resolve(BLIB_DATA_FOLDER)
            .resolve(GLOBAL_FOLDER)
            .resolve(MEMBERSHIPS_FOLDER);
    }

    public static Path getDataDirectory(MinecraftServer server, String namespace) {
        return getBlibDataPath(server)
            .resolve(namespace)
            .resolve(GLOBAL_FOLDER)
            .resolve(DATA_FOLDER);
    }

    public static CompoundTag readCompressed(Path path) {
        return SafeNbtIo.read(path, "faction data");
    }

    /**
     * Returns null when the file was damaged and has been set aside.
     */
    public static CompoundTag readCompressedOrNull(Path path) {
        return SafeNbtIo.readOrNull(path, "faction data");
    }

    public static boolean writeCompressed(Path path, CompoundTag tag) {
        return SafeNbtIo.write(path, tag, "faction data");
    }
}
