package com.blib.internal.mixin.compat.create;

import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;
import com.blib.internal.facade.ExternalFacadeCoverCarrier;

/**
 * Dec 1 - a moving Create contraption is drawn from its own stand-in world; give that world the covers the contraption
 * carries, so covered pipes show while it moves. Optional: does nothing without Create.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.contraptions.render.ClientContraption", remap = false)
public abstract class MixinClientContraption_ExternalFacadeCover {

    @Unique
    private static volatile Field blib$contraptionField;

    @Unique
    private static volatile Field blib$renderLevelField;

    @Inject(method = "setupRenderLevelAndRenderedBlockEntities", at = @At("TAIL"), remap = false)
    private void blib$coverRenderLevel(CallbackInfo ci) {
        try {
            var contraptionField = blib$contraptionField;
            var renderLevelField = blib$renderLevelField;

            if (contraptionField == null || renderLevelField == null) {
                contraptionField = blib$field(getClass(), "contraption");
                renderLevelField = blib$field(getClass(), "renderLevel");
                contraptionField.setAccessible(true);
                renderLevelField.setAccessible(true);
                blib$contraptionField = contraptionField;
                blib$renderLevelField = renderLevelField;
            }

            if (
                contraptionField.get(this) instanceof ExternalFacadeCoverCarrier carrier
                    && renderLevelField.get(this) instanceof Level renderLevel
            ) {
                carrier.blib$carriedCovers().forEach((pos, cover) -> ExternalFacadeCovers.putVirtual(renderLevel, pos, cover));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Create changed shape: the contraption simply draws without covers; it still keeps them.
        }
    }

    /** The field on this class or the nearest parent that has it (Create subclasses ClientContraption for trains). */
    @Unique
    private static Field blib$field(Class<?> type, String name) throws NoSuchFieldException {
        for (var current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // keep looking up
            }
        }

        throw new NoSuchFieldException(name);
    }
}
