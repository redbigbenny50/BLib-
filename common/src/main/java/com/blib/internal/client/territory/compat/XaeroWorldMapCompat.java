package com.blib.internal.client.territory.compat;

import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.ApiStatus;

import com.blib.api.BLibAPI;
import com.blib.mod.BLib;

@ApiStatus.Internal
public class XaeroWorldMapCompat {

    private static boolean isLoaded = false;

    // Looked up once; the contested-claim blink calls these twice a second.
    private static java.lang.reflect.Method invalidateAllMethod;

    private static java.lang.reflect.Method invalidateChunkMethod;

    public static void init() {
        isLoaded = BLibAPI.isModLoaded("xaeroworldmap") && isHighlighterApiAvailable();
    }

    public static boolean isLoaded() {
        return isLoaded;
    }

    public static void invalidateAll() {
        if (!isLoaded) {
            return;
        }

        try {
            if (invalidateAllMethod == null) {
                invalidateAllMethod = highlighterClass().getMethod("invalidateAll");
            }

            invalidateAllMethod.invoke(null);
        } catch (Throwable throwable) {
            // Same reasoning as the availability probe: a failure here means the integration is unusable, not that the
            // game should stop. Latching isLoaded off stops it being retried every invalidation.
            isLoaded = false;
        }
    }

    public static void invalidateChunk(int chunkX, int chunkZ) {
        if (!isLoaded) {
            return;
        }

        try {
            if (invalidateChunkMethod == null) {
                invalidateChunkMethod = highlighterClass().getMethod("invalidateChunk", int.class, int.class);
            }

            invalidateChunkMethod.invoke(null, chunkX, chunkZ);
        } catch (Throwable throwable) {
            isLoaded = false;
        }
    }

    public static boolean contestedBlinkPhase() {
        var level = Minecraft.getInstance().level;
        var gameTime = level == null ? 0L : level.getGameTime();

        return (gameTime / 10L) % 2L == 0L;
    }

    /**
     * Whether Xaero's highlighter API is present and usable.
     * <p>
     * Catches {@code Throwable} on purpose; don't narrow it. Loading a class runs the mixin transformer, so this probe
     * also runs every other mod's mixins that target Xaero. A broken one throws {@code MixinTransformerError}, an
     * {@code Error} that is not a {@code LinkageError}, and would otherwise crash the game with BLib in the stack. Any
     * failure just means the integration is unavailable.
     */
    private static boolean isHighlighterApiAvailable() {
        try {
            Class.forName("xaero.map.highlight.ChunkHighlighter", false, XaeroWorldMapCompat.class.getClassLoader());
            Class.forName("xaero.map.highlight.HighlighterRegistry", false, XaeroWorldMapCompat.class.getClassLoader());
            Class.forName("xaero.map.WorldMapSession", false, XaeroWorldMapCompat.class.getClassLoader());
            highlighterClass();
            return true;
        } catch (Throwable throwable) {
            BLib.LOGGER.warn(
                "Xaero world map highlighter API is unavailable - map highlighting will be disabled. This is usually "
                    + "another mod's Xaero integration failing to apply, not Xaero itself.",
                throwable
            );

            return false;
        }
    }

    private static Class<?> highlighterClass() throws ClassNotFoundException {
        return Class.forName(
            "com.blib.internal.client.territory.compat.xaero.BLibChunkHighlighter",
            false,
            XaeroWorldMapCompat.class.getClassLoader()
        );
    }

    private XaeroWorldMapCompat() {}
}
