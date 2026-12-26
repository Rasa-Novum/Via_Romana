package net.rasanovum.viaromana.util;

import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.init.ContentInit;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.rasanovum.viaromana.ViaRomana;

public class EffectUtils {
    public static void applyEffect(Entity entity, String effectName) {
        if (!(entity instanceof LivingEntity living) || entity.level().isClientSide()) return;
        int fatigueSeconds = ViaRomanaConfig.travel_fatigue;
        if (fatigueSeconds <= 0) return;
        var fatigue = travellersFatigue();
        if (fatigue != null && ContentInit.TRAVELLERS_FATIGUE.id().getPath().equals(effectName)) {
            living.addEffect(new MobEffectInstance(fatigue, fatigueSeconds * 20, 0, false, false));
        } else {
            ViaRomana.LOGGER.warn("Failed to apply effect: {} not found in registry", effectName);
        }
    }

    public static boolean hasTravellersFatigue(LivingEntity entity) {
        return getTravellersFatigue(entity) != null;
    }

    public static MobEffectInstance getTravellersFatigue(LivingEntity entity) {
        var fatigue = travellersFatigue();
        return fatigue == null ? null : entity.getEffect(fatigue);
    }

    //? if <1.21 {
    /*public static MobEffect travellersFatigue() {
        return BuiltInRegistries.MOB_EFFECT.get(ContentInit.TRAVELLERS_FATIGUE.id());
    }
    *///?} else {
    public static Holder<MobEffect> travellersFatigue() {
        //? if >=26.1 {
        /*return BuiltInRegistries.MOB_EFFECT.get(ContentInit.TRAVELLERS_FATIGUE.id()).orElse(null);
        *///?} else {
        return BuiltInRegistries.MOB_EFFECT.getHolder(ContentInit.TRAVELLERS_FATIGUE.id()).orElse(null);
        //?}
    }
    //?}
}
