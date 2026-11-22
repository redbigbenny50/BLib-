package com.blib.mod.common.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.ApiStatus;

import com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug;

/**
 * Nov 10 - {@code /blib debug climbing on|off}: writes what every climbing mob near you decides to the game log, tagged
 * {@code [ClimbDebug]}. See {@link SurfaceClimbDebug}. Per player; nothing is saved.
 */
@ApiStatus.Internal
public final class BLibDebugCommands {

    private BLibDebugCommands() {
        throw new UnsupportedOperationException();
    }

    /** {@return the {@code debug} branch of {@code /blib}} */
    public static LiteralArgumentBuilder<CommandSourceStack> build() {
        return Commands.literal("debug")
            .then(
                Commands.literal("climbing")
                    .then(Commands.literal("on").executes(context -> set(context.getSource(), true)))
                    .then(Commands.literal("off").executes(context -> set(context.getSource(), false)))
            );
    }

    private static int set(CommandSourceStack source, boolean on) {
        var player = source.getPlayer();

        if (player == null) {
            source.sendFailure(Component.literal("Climb logging follows a player - run this as a player."));
            return 0;
        }

        SurfaceClimbDebug.setWatching(player.getUUID(), on);

        source.sendSuccess(
            () -> Component.literal(
                on
                    ? "Climb logging ON: climbers within " + (int) SurfaceClimbDebug.WATCH_RANGE
                        + " blocks of you write [ClimbDebug] lines to latest.log. Planted limbs are marked: green "
                        + "sparkle = the spot on the block, small flame = the limb's tip; each also logs how far its "
                        + "tip is off the face. /blib debug climbing off to stop."
                    : "Climb logging OFF."
            ).withStyle(ChatFormatting.GOLD),
            false
        );

        return 1;
    }
}
