package com.blib.internal.common.property;

import net.minecraft.server.MinecraftServer;
import org.jetbrains.annotations.ApiStatus;

import com.blib.api.common.property.v1.BLibProperties;
import com.blib.api.common.registry.v1.BLibBuiltInRegistries;
import com.blib.mod.BLib;

@ApiStatus.Internal
public final class BLibPropertyContainerSaveHandler {

    public static final BLibPropertyContainerSaveHandler INSTANCE = new BLibPropertyContainerSaveHandler();

    private BLibPropertyContainerSaveHandler() {}

    public void save(MinecraftServer server) {
        for (var entry : BLibBuiltInRegistries.PROPERTY_CONTAINER_TYPES) {
            var container = entry.container();

            if (!container.isDirty()) {
                continue;
            }

            var result = BLibProperties.save(entry.filePath(), container, container.getSchema());

            // A failed write stays dirty and is tried again at the next save, as every other BLib save does.
            if (result.isErr()) {
                BLib.LOGGER.error("Failed to save property container: {}", result.unwrapErr());
                continue;
            }

            container.clearDirty();
        }
    }
}
