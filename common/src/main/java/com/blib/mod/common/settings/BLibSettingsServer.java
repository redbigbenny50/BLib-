package com.blib.mod.common.settings;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;

import com.blib.api.common.settings.v1.BLibSettings;
import com.blib.mod.BLib;
import com.blib.mod.common.network.packet.C2SSettingsPayload;
import com.blib.mod.common.network.packet.S2CSettingsPayload;

/**
 * Nov 30 - the server side of the settings screen: {@code /avp <module> settings}, sending values, taking changes.
 */
public final class BLibSettingsServer {

    /** The words after /avp. A module that is not installed opens on the first one that is. */
    private static final String[] MODULES = { "alien", "human", "predator", "blib" };

    private BLibSettingsServer() {}

    /**
     * {@code /avp alien settings} and the rest. Anyone may open it: [stated] non-ops see every setting but can't change
     * them, which is checked when a change arrives, not here.
     */
    public static LiteralArgumentBuilder<CommandSourceStack> command() {
        var root = Commands.literal("avp");

        for (var module : MODULES) {
            root.then(
                Commands.literal(module)
                    .then(
                        Commands.literal("settings")
                            .executes(context -> {
                                send(context.getSource().getPlayerOrException(), module, true, "");
                                return 1;
                            })
                    )
            );
        }

        return root;
    }

    public static void send(ServerPlayer player, String module, boolean open, String message) {
        var keys = new ArrayList<String>();
        var values = new ArrayList<String>();
        BLibSettings.snapshot(player.server, keys, values);

        var pendingKeys = new ArrayList<String>();
        var pendingValues = new ArrayList<String>();
        BLibSettings.pending().forEach((key, value) -> {
            pendingKeys.add(key);
            pendingValues.add(value);
        });

        if (BLibSettings.module(module) == null) {
            var first = BLibSettings.modules();

            if (first.isEmpty()) {
                player.sendSystemMessage(Component.literal("No module has any settings."));
                return;
            }

            module = first.get(0).id();
        }

        BLib.MOD.networking()
            .sendToClient(
                player,
                new S2CSettingsPayload(module, open, BLibSettings.canEdit(player), keys, values, pendingKeys, pendingValues, message)
            );
    }

    public static void handle(C2SSettingsPayload payload, Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }

        if (payload.key().isEmpty()) {
            send(serverPlayer, payload.value(), false, "");
            return;
        }

        var refused = BLibSettings.change(serverPlayer, payload.key(), payload.value());

        if (refused == null) {
            BLib.LOGGER.info("[BLib] Settings: {} set {} = {}", serverPlayer.getGameProfile().getName(), payload.key(), payload.value());
        }

        send(serverPlayer, moduleOf(payload.key()), false, refused == null ? "" : refused);
    }

    private static String moduleOf(String key) {
        var colon = key.indexOf(':');
        return colon < 0 ? "blib" : key.substring(0, colon);
    }
}
