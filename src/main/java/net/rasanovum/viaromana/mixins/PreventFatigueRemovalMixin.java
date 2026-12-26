package net.rasanovum.viaromana.mixins;

import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import net.minecraft.server.commands.EffectCommands;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.rasanovum.viaromana.util.EffectUtils;

import java.util.Map;

@Mixin(LivingEntity.class)
public abstract class PreventFatigueRemovalMixin {
    @Shadow
    @Final
    //? if <1.21 {
    /*private Map<MobEffect, MobEffectInstance> activeEffects;
    *///?} else {
    private Map<Holder<MobEffect>, MobEffectInstance> activeEffects;
    //?}

    @Unique
    private MobEffectInstance viaromana_storedFatigueEffect = null;

    @Inject(method = "removeEffectNoUpdate", at = @At("HEAD"), cancellable = true)
    //? if <1.21 {
    /*private void viaromana_preventNonCommandRemoval(MobEffect effect, CallbackInfoReturnable<MobEffectInstance> cir) {
        if (effect == EffectUtils.travellersFatigue()) {
    *///?} else {
    private void viaromana_preventNonCommandRemoval(Holder<MobEffect> effect, CallbackInfoReturnable<MobEffectInstance> cir) {
        Holder<MobEffect> fatigueEffect = EffectUtils.travellersFatigue();
        if (fatigueEffect != null && effect.value() == fatigueEffect.value()) {
            //?}
            LivingEntity self = (LivingEntity) (Object) this;
            if (!self.level().isClientSide() && !viaromana$isCommandInvocation()) {
                cir.setReturnValue(null);
            }
        }
    }

    @Inject(method = "removeAllEffects", at = @At("HEAD"), cancellable = true)
    private void viaromana_storeFatigueEffect(CallbackInfoReturnable<Boolean> cir) {
        viaromana_storedFatigueEffect = null;
        LivingEntity self = (LivingEntity) (Object) this;
        if (self.level().isClientSide()) {
            return;
        }
        MobEffectInstance fatigueEffect = EffectUtils.getTravellersFatigue(self);
        if (fatigueEffect != null && !viaromana$isCommandInvocation()) {
            if (activeEffects.size() == 1) {
                cir.setReturnValue(false);
                return;
            }
            viaromana_storedFatigueEffect = activeEffects.remove(fatigueEffect.getEffect());
        }
    }

    @Inject(method = "removeAllEffects", at = @At("RETURN"))
    private void viaromana_restoreTravellerFatigue(CallbackInfoReturnable<Boolean> cir) {
        MobEffectInstance storedFatigue = viaromana_storedFatigueEffect;
        viaromana_storedFatigueEffect = null;
        if (storedFatigue != null) {
            activeEffects.put(storedFatigue.getEffect(), storedFatigue);
        }
    }

    @Unique
    private static boolean viaromana$isCommandInvocation() {
        for (StackTraceElement element : Thread.currentThread().getStackTrace()) {
            if (element.getClassName().equals(EffectCommands.class.getName())) {
                return true;
            }
        }
        return false;
    }
}
