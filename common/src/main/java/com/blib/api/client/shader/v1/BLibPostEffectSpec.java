package com.blib.api.client.shader.v1;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Declarative post-effect: id, fragment shader, requested inputs, uniforms, active-state supplier and priority. The
 * fragment shader id names a core shader: {@code assets/<ns>/shaders/core/<path>.json} plus its {@code .fsh} (the
 * vertex shader can be {@code blib:blib_post/passthrough}). The JSON lists every sampler and uniform the shader uses,
 * standard ones included, since only declared ones can be set; the scene colour arrives as {@code DiffuseSampler}.
 * Effects run in ascending priority, higher ones compositing on top.
 * <p>
 * {@code needsEntitiesWhen} says whether the effect reads the per-entity inputs this frame. Under a shader pack or Veil
 * those inputs need an extra pass that redraws every entity, so an effect that is up but not reading them (a mode that
 * only recolours the scene) can skip that cost. Defaults to always.
 */
public record BLibPostEffectSpec(
    ResourceLocation id,
    ResourceLocation fragmentShader,
    Set<BLibPostEffectInput> inputs,
    List<BLibPostEffectUniform> uniforms,
    BooleanSupplier enabledWhen,
    int priority,
    BooleanSupplier needsEntitiesWhen
) {

    /** Old shape, kept so existing callers still compile: the entity inputs are always wanted. */
    public BLibPostEffectSpec(
        ResourceLocation id,
        ResourceLocation fragmentShader,
        Set<BLibPostEffectInput> inputs,
        List<BLibPostEffectUniform> uniforms,
        BooleanSupplier enabledWhen,
        int priority
    ) {
        this(id, fragmentShader, inputs, uniforms, enabledWhen, priority, () -> true);
    }

    public BLibPostEffectSpec {
        inputs = inputs.isEmpty() ? Set.of() : EnumSet.copyOf(inputs);
        uniforms = uniforms.isEmpty() ? List.of() : List.copyOf(uniforms);
    }

    public static Builder builder(ResourceLocation id, ResourceLocation fragmentShader) {
        return new Builder(id, fragmentShader);
    }

    public static final class Builder {

        private final ResourceLocation id;

        private final ResourceLocation fragmentShader;

        private final EnumSet<BLibPostEffectInput> inputs = EnumSet.noneOf(BLibPostEffectInput.class);

        private final List<BLibPostEffectUniform> uniforms = new ArrayList<>();

        private BooleanSupplier enabledWhen = () -> true;

        private int priority;

        private BooleanSupplier needsEntitiesWhen = () -> true;

        private Builder(ResourceLocation id, ResourceLocation fragmentShader) {
            this.id = id;
            this.fragmentShader = fragmentShader;
        }

        public Builder withInput(BLibPostEffectInput input) {
            this.inputs.add(input);
            return this;
        }

        public Builder withUniform(BLibPostEffectUniform uniform) {
            this.uniforms.add(uniform);
            return this;
        }

        public Builder enabledWhen(BooleanSupplier supplier) {
            this.enabledWhen = supplier;
            return this;
        }

        public Builder priority(int priority) {
            this.priority = priority;
            return this;
        }

        /** Only read under a shader pack or Veil; see the class doc. */
        public Builder needsEntitiesWhen(BooleanSupplier supplier) {
            this.needsEntitiesWhen = supplier;
            return this;
        }

        public BLibPostEffectSpec build() {
            return new BLibPostEffectSpec(id, fragmentShader, inputs, uniforms, enabledWhen, priority, needsEntitiesWhen);
        }
    }
}
