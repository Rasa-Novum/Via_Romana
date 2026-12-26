package net.rasanovum.viaromana.mixins.client;

import net.minecraft.client.player.AbstractClientPlayer;
//? if >=1.21
import net.minecraft.core.Holder;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.rasanovum.viaromana.speed.FieldOfViewHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(AbstractClientPlayer.class)
public abstract class AbstractClientPlayerMixin {

    //? if <1.21 {
    /*@Redirect(method = "getFieldOfViewModifier", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/AbstractClientPlayer;getAttributeValue(Lnet/minecraft/world/entity/ai/attributes/Attribute;)D"), require = 1)
    private double viaromana_movementSpeed(AbstractClientPlayer player, Attribute attribute) {
    *///?} else {
    @Redirect(method = "getFieldOfViewModifier", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/AbstractClientPlayer;getAttributeValue(Lnet/minecraft/core/Holder;)D"), require = 1)
    private double viaromana_movementSpeed(AbstractClientPlayer player, Holder<Attribute> attribute) {
    //?}
        return attribute == Attributes.MOVEMENT_SPEED
                ? FieldOfViewHelper.movementSpeed(player)
                : player.getAttributeValue(attribute);
    }
}
