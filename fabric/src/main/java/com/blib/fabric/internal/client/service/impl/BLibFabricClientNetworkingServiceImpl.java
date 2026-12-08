package com.blib.fabric.internal.client.service.impl;

import com.just.core.functional.result.Result;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.jetbrains.annotations.ApiStatus;

import com.blib.api.common.network.v1.BLibSendError;
import com.blib.internal.client.service.BLibClientNetworkingService;

@ApiStatus.Internal
public class BLibFabricClientNetworkingServiceImpl implements BLibClientNetworkingService {

    @Override
    public Result<Void, BLibSendError> sendToServer(CustomPacketPayload payload) {
        // No connection yet: the engine workspace can be opened from the title screen, where panels may send packets
        // before any world loads, and ClientPlayNetworking.send would throw. Callers that care can react to
        // NotConnected; callers that ignore the result are unaffected.
        if (Minecraft.getInstance().getConnection() == null) {
            return Result.err(BLibSendError.NotConnected.INSTANCE);
        }
        ClientPlayNetworking.send(payload);
        return Result.ok(null);
    }
}
