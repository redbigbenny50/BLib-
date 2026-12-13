package com.blib.internal.client.animation.easing;

import it.unimi.dsi.fastutil.doubles.Double2DoubleFunction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

import com.blib.internal.client.animation.Interpolations;
import com.blib.internal.client.animation.track.keyframe.AzAnimationPoint;
import com.blib.internal.client.animation.track.keyframe.AzKeyframe;

public interface AzEasingType {

    String name();

    Double2DoubleFunction buildTransformer(Double value);

    StreamCodec<FriendlyByteBuf, AzEasingType> STREAM_CODEC = StreamCodec.of(
        (buf, val) -> buf.writeUtf(val.name()),
        buf -> {
            // name() is the display name ("Catmull-Rom", "Bezier After") for two types, not their registry key
            // ("catmullrom", "bezier_after"): read both forms.
            var name = buf.readUtf();
            var type = AzEasingTypeRegistry.getOrNull(name);
            if (type == null) {
                type = AzEasingTypeRegistry.getOrNull(name.toLowerCase(java.util.Locale.ROOT).replace("-", "").replace(' ', '_'));
            }
            return Objects.requireNonNull(type, name);
        }
    );

    default double apply(AzAnimationPoint animationPoint) {
        Double easingVariable = null;
        var keyframe = animationPoint.keyframe();

        if (keyframe != null && !keyframe.easingArgs().isEmpty())
            easingVariable = keyframe.easingArgs().get(0).get();

        return apply(animationPoint, easingVariable, animationPoint.currentTick() / animationPoint.transitionLength());
    }

    default double apply(AzAnimationPoint animationPoint, Double easingValue, double lerpValue) {
        if (animationPoint.currentTick() >= animationPoint.transitionLength())
            return (float) animationPoint.animationEndValue();

        return Interpolations.lerp(
            animationPoint.animationStartValue(),
            animationPoint.animationEndValue(),
            buildTransformer(easingValue).get(lerpValue)
        );
    }

    /**
     * Returns the curve this type would use for {@code keyframe}, so it can be baked at load, or {@code null} (the
     * default) when it can only be resolved at playback, e.g. a Molang argument.
     *
     * @param keyframe a keyframe whose easing type is this type
     */
    @Nullable
    default Double2DoubleFunction resolveTransformer(AzKeyframe<?> keyframe) {
        return null;
    }

    default boolean usesKeyframeData() {
        return false;
    }
}
