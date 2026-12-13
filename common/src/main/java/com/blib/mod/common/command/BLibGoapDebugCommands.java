package com.blib.mod.common.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.ApiStatus;

import java.util.function.BiConsumer;

import com.blib.mod.client.render.goap.GOAPDebugClient;

/**
 * The {@code /blibclient goap} client command: run it looking at a mob to see its GOAP brain (operators only), again to
 * stop; {@code next} and {@code prev} turn the world state pages.
 */
@ApiStatus.Internal
public final class BLibGoapDebugCommands {

    private BLibGoapDebugCommands() {}

    public static <S> LiteralArgumentBuilder<S> build(BiConsumer<S, Component> feedback) {
        return LiteralArgumentBuilder.<S>literal("goap")
            .executes(ctx -> {
                feedback.accept(ctx.getSource(), GOAPDebugClient.toggle());
                return 1;
            })
            .then(LiteralArgumentBuilder.<S>literal("next").executes(ctx -> {
                feedback.accept(ctx.getSource(), GOAPDebugClient.turnPage(1));
                return 1;
            }))
            .then(LiteralArgumentBuilder.<S>literal("prev").executes(ctx -> {
                feedback.accept(ctx.getSource(), GOAPDebugClient.turnPage(-1));
                return 1;
            }));
    }
}
