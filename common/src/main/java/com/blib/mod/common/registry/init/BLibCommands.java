package com.blib.mod.common.registry.init;

import net.minecraft.commands.Commands;
import org.jetbrains.annotations.ApiStatus;

import com.blib.api.common.registry.v1.impl.BLibCommandRegistry;
import com.blib.mod.BLib;
import com.blib.mod.common.command.BLibPerfCommands;
import com.blib.mod.common.command.BLibPlayerClaimCommands;
import com.blib.mod.common.command.BLibPropertyCommands;
import com.blib.mod.common.command.BLibReputationCommands;

@ApiStatus.Internal
public class BLibCommands {

    private static final BLibCommandRegistry REGISTRY = new BLibCommandRegistry(BLib.MOD);

    public static void initialize() {
        var root = Commands.literal("blib")
            .requires(source -> source.hasPermission(2))
            .then(BLibReputationCommands.build())
            .then(BLibPropertyCommands.build())
            .then(BLibPerfCommands.build())
            // Nov 10 - /blib debug climbing on|off.
            .then(com.blib.mod.common.command.BLibDebugCommands.build());

        REGISTRY.register(root);
        REGISTRY.register(BLibPlayerClaimCommands.build());
        // Nov 30 - /avp <module> settings, open to everyone (non-ops can look, not change).
        REGISTRY.register(com.blib.mod.common.settings.BLibSettingsServer.command());
    }
}
