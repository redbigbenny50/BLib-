package com.blib.internal.mixin;

import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MilkBucketItem;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

import com.blib.api.common.tag.v1.BLibMobEffectTags;

/**
 * Effects tagged {@link BLibMobEffectTags#MILK_IMMUNE} survive milk: snapshot them at HEAD of {@code finishUsingItem},
 * restore them unchanged at RETURN. Don't redirect the inner wipe call instead: vanilla and NeoForge call different
 * methods. Snapshots sit on a {@link ThreadLocal} stack in case of nested calls.
 */
@Mixin(MilkBucketItem.class)
public abstract class MixinMilkBucketItem_PreserveTaggedEffects {

    private static final ThreadLocal<List<List<MobEffectInstance>>> BLIB_SNAPSHOT_STACK = ThreadLocal.withInitial(ArrayList::new);

    @Inject(method = "finishUsingItem", at = @At("HEAD"))
    private void blib$snapshotMilkImmuneEffects(ItemStack stack, Level level, LivingEntity entity, CallbackInfoReturnable<ItemStack> cir) {
        if (level.isClientSide())
            return;

        var preserved = new ArrayList<MobEffectInstance>();
        for (var instance : entity.getActiveEffects()) {
            if (instance.getEffect().is(BLibMobEffectTags.MILK_IMMUNE)) {
                preserved.add(new MobEffectInstance(instance));
            }
        }
        BLIB_SNAPSHOT_STACK.get().add(preserved);
    }

    @Inject(method = "finishUsingItem", at = @At("RETURN"))
    private void blib$restoreMilkImmuneEffects(ItemStack stack, Level level, LivingEntity entity, CallbackInfoReturnable<ItemStack> cir) {
        if (level.isClientSide())
            return;

        var stack2 = BLIB_SNAPSHOT_STACK.get();
        if (stack2.isEmpty())
            return;

        var preserved = stack2.remove(stack2.size() - 1);
        for (var snapshot : preserved) {
            entity.addEffect(snapshot);
        }
    }
}
