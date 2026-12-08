package com.blib.api.client.posteffect.v1;

import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Thread-local per-bone lighting context. A consumer pushes a frame around its entity render so the
 * {@code ModelPart.compile} mixin can sample world light at each bone; {@code blockLightFloor} sets a minimum block
 * light (high for hot entities, 0 otherwise). Render thread only; the frame is cleared by {@link #pop()}.
 */
public final class BLibPerBoneLightContext {

    public record Frame(
        Level level,
        Vec3 cameraPos,
        int blockLightFloor
    ) {}

    private static @Nullable Frame current;

    private BLibPerBoneLightContext() {
        throw new UnsupportedOperationException();
    }

    public static void push(Level level, Vec3 cameraPos, int blockLightFloor) {
        current = new Frame(level, cameraPos, blockLightFloor);
    }

    public static void pop() {
        current = null;
    }

    public static @Nullable Frame current() {
        return current;
    }
}
