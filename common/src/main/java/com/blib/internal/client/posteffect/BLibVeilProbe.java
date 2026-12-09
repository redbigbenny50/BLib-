package com.blib.internal.client.posteffect;

import com.mojang.blaze3d.systems.RenderSystem;
import org.jetbrains.annotations.ApiStatus;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.HashSet;
import java.util.Set;

import com.blib.mod.BLib;

/**
 * Diagnostic ({@code -Dblib.veil.probe=true}) for entity classification under Veil: logs, once per entity shader,
 * which GL program actually draws, whether it has BLib's mask output, and the draw framebuffer state.
 * Stops after {@code MAX_REPORTS}; any failure turns it off.
 */
@ApiStatus.Internal
public final class BLibVeilProbe {

    private static final boolean ENABLED = Boolean.getBoolean("blib.veil.probe");

    /** Distinct shaders to report before going quiet. */
    private static final int MAX_REPORTS = 40;

    private static final int GL_CURRENT_PROGRAM = 35725;

    private static final int GL_DRAW_FRAMEBUFFER_BINDING = 36006;

    private static final int GL_DRAW_BUFFER1 = 34854;

    private static final int GL_COLOR_WRITEMASK = 3107;

    private static final Set<String> REPORTED = new HashSet<>();

    private static boolean failed;

    private static boolean headerLogged;

    private BLibVeilProbe() {
        throw new UnsupportedOperationException();
    }

    /** Called just before a buffered draw, with the shader already applied. */
    public static void onDraw() {
        if (!ENABLED || failed || REPORTED.size() >= MAX_REPORTS) {
            return;
        }

        try {
            var shader = RenderSystem.getShader();

            if (shader == null) {
                return;
            }

            var name = shader.getName();

            if (!(name.startsWith("rendertype_entity") || name.startsWith("rendertype_armor")) || !REPORTED.add(name)) {
                return;
            }

            if (!headerLogged) {
                headerLogged = true;
                BLib.LOGGER.info(
                    "[VeilProbe] veilLoaded={} shaderPackActive={} classificationPass={}",
                    BLibIrisCompat.isVeilLoaded(),
                    BLibIrisCompat.isShaderPackActive(),
                    BLibIrisClassificationPass.isInsidePass()
                );
            }

            var owned = shader.getId();
            var bound = GL11.glGetInteger(GL_CURRENT_PROGRAM);
            BLib.LOGGER.info(
                "[VeilProbe] {} ownedProgram={} boundProgram={} same={} maskOutInOwned={} maskOutInBound={} drawFbo={} drawBuffer1={} buffer1Writable={}",
                name,
                owned,
                bound,
                owned == bound,
                GL30.glGetFragDataLocation(owned, "blib_entityMask"),
                bound == 0 ? -2 : GL30.glGetFragDataLocation(bound, "blib_entityMask"),
                GL11.glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING),
                GL11.glGetInteger(GL_DRAW_BUFFER1),
                GL30.glGetBooleani(GL_COLOR_WRITEMASK, 1)
            );
        } catch (Throwable throwable) {
            failed = true;
            BLib.LOGGER.warn("[VeilProbe] disabled after an error: {}", throwable.toString());
        }
    }
}
