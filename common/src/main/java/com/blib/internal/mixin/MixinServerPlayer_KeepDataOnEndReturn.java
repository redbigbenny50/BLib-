package com.blib.internal.mixin;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.api.common.data_sync.v1.model.DataUser;
import com.blib.api.common.dismemberment.v1.Dismemberable;

/**
 * Returning from the End builds a new player, and vanilla's {@code restoreFrom} copies none of BLib's per-entity data.
 * The saved data values (mods' persistent keys, such as acid poisoning) and dismemberment are copied with the same save
 * and load a relog uses. Only for that return ({@code keepEverything}); a death still starts the new player fresh.
 */
@Mixin(ServerPlayer.class)
public abstract class MixinServerPlayer_KeepDataOnEndReturn {

    @Inject(method = "restoreFrom", at = @At("TAIL"))
    private void blib$keepDataOnEndReturn(ServerPlayer oldPlayer, boolean keepEverything, CallbackInfo ci) {
        if (!keepEverything) {
            return;
        }

        var data = new CompoundTag();
        ((DataUser) oldPlayer).getDataContainer().save(data);
        ((DataUser) this).getDataContainer().load(data);

        var oldLimbs = ((Dismemberable) oldPlayer).getDismembermentManager();
        var newLimbs = ((Dismemberable) this).getDismembermentManager();

        if (oldLimbs != null && newLimbs != null) {
            var limbs = new CompoundTag();
            oldLimbs.save(limbs);
            newLimbs.load(limbs);
        }
    }
}
