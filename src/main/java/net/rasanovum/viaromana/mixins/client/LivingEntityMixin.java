package net.rasanovum.viaromana.mixins.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.ItemSteerable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromana.addons.builtin.destination.teleportmap.TeleportMapScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {
    @ModifyVariable(method = "travel", at = @At("HEAD"), argsOnly = true)
    private Vec3 viaromana_pauseItemSteerable(Vec3 input) {
        Minecraft minecraft = Minecraft.getInstance();
        if ((Object) this instanceof ItemSteerable
                && minecraft.player != null
                && minecraft.player.getVehicle() == (Object) this
                && ClientCompat.screen(minecraft) instanceof TeleportMapScreen) {
            return Vec3.ZERO;
        }
        return input;
    }
}
