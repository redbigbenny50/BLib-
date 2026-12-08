package com.blib.internal.mixin.posteffect;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.shaders.Program;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.List;

import com.blib.internal.client.posteffect.BLibEntityShaderPatcher;

/**
 * Runs entity-family shader source through {@link BLibEntityShaderPatcher} at {@code glShaderSource}, adding the MRT
 * outputs so normal entity draws fill the entity-mask and lightmap attachments. The preprocessed chunks are joined,
 * patched and passed back as a single-entry list.
 */
@Mixin(Program.class)
public abstract class MixinProgram_EntityShaderPatch {

    @ModifyArg(
        method = "compileShaderInternal",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/GlStateManager;glShaderSource(ILjava/util/List;)V"
        ),
        index = 1
    )
    private static List<String> blib$patchEntityShaderSource(
        List<String> source,
        @Local(argsOnly = true) Program.Type type,
        @Local(argsOnly = true, ordinal = 0) String name
    ) {
        // A shader is being (re)compiled, so program ids are about to be reused: drop the per-program uniform location
        // caches, or a resource reload (F3+T) leaves them pointing at stale programs.
        com.blib.internal.client.posteffect.BLibGbufferUniforms.clearProgramCaches();

        var joined = String.join("", source);
        var patched = BLibEntityShaderPatcher.transform(name, type, joined);

        if (patched == joined) {
            return source;
        }

        return List.of(patched);
    }
}
