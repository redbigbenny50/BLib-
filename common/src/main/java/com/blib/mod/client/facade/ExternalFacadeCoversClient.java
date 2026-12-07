package com.blib.mod.client.facade;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.ApiStatus;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;
import com.blib.internal.mixin.MixinRenderChunkRegion_Accessor;
import com.blib.mod.common.network.packet.S2CExternalFacadeCoversPayload;

/** Dec 1 - the client half of {@link ExternalFacadeCovers}: storing what the server sends and re-drawing it. */
@ApiStatus.Internal
public final class ExternalFacadeCoversClient {

    private static final String SODIUM_SLICE = "net.caffeinemc.mods.sodium.client.world.LevelSlice";

    private static final String CREATE_WRAPPER = "com.simibubi.create.foundation.utility.worldWrappers.WrappedBlockAndTintGetter";

    private static volatile boolean installed;

    private ExternalFacadeCoversClient() {}

    /** Lets chunk-render regions find their level: vanilla's carries it; Sodium's slice is always the client level. */
    public static void install() {
        if (installed) {
            return;
        }

        installed = true;
        // Dec 6 - cover light is only kept for the real client world, not a contraption's or a preview's stand-in.
        com.blib.internal.facade.FacadeCoverLights.setRealClientLevel(
            level -> level instanceof net.minecraft.client.multiplayer.ClientLevel
        );
        Class<?> sodiumSlice;

        try {
            sodiumSlice = Class.forName(SODIUM_SLICE, false, ExternalFacadeCoversClient.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            sodiumSlice = null;
        }

        // Create draws a moving contraption through a wrapper round its stand-in world (WrappedBlockAndTintGetter).
        java.lang.reflect.Field createWrapped;

        try {
            var wrapper = Class.forName(CREATE_WRAPPER, false, ExternalFacadeCoversClient.class.getClassLoader());
            createWrapped = wrapper.getDeclaredField("wrapped");
            createWrapped.setAccessible(true);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            createWrapped = null;
        }

        var slice = sodiumSlice;
        var wrapped = createWrapped;
        ExternalFacadeCovers.setClientRegionLevel(start -> {
            var getter = start;

            for (var depth = 0; depth < 4 && getter != null; depth++) {
                if (getter instanceof net.minecraft.world.level.Level level) {
                    return level;
                }

                if (getter instanceof RenderChunkRegion region) {
                    return ((MixinRenderChunkRegion_Accessor) region).blib$getLevel();
                }

                if (slice != null && slice.isInstance(getter)) {
                    return Minecraft.getInstance().level;
                }

                if (wrapped == null || !wrapped.getDeclaringClass().isInstance(getter)) {
                    return null;
                }

                try {
                    getter = (net.minecraft.world.level.BlockGetter) wrapped.get(getter);
                } catch (IllegalAccessException | RuntimeException e) {
                    return null;
                }
            }

            return null;
        });
    }

    public static void onCovers(S2CExternalFacadeCoversPayload payload) {
        var minecraft = Minecraft.getInstance();
        var level = minecraft.level;

        if (level == null) {
            return;
        }

        install();
        ExternalFacadeCovers.receive(level, payload.entries());

        for (var entry : payload.entries()) {
            var pos = BlockPos.of(entry.pos());
            minecraft.levelRenderer.setBlocksDirty(pos.getX(), pos.getY(), pos.getZ(), pos.getX(), pos.getY(), pos.getZ());

            // Light only changes for a disguised cover or one coming off; a whole chunk of bare frames costs nothing.
            if ((entry.facade() < 0 || entry.disguise() >= 0) && level.hasChunkAt(pos)) {
                com.blib.internal.facade.FacadeCoverLights.relight(level, pos);
            }
        }
    }
}
