package net.rasanovum.cartography.mixins.client;

import com.mojang.blaze3d.systems.RenderSystem;
import org.spongepowered.asm.mixin.Mixin;
//? if <26.1 {
import net.rasanovum.cartography.client.gui.MapOverlayTarget;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
//?}

@Mixin(value = RenderSystem.class, remap = false)
abstract class MapOverlayScissorMixin {
    //? if <26.1 {
    @ModifyVariable(method = "enableScissor", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static int cartography$overlayScissorX(int x) {
        return MapOverlayTarget.scissorX(x);
    }

    @ModifyVariable(method = "enableScissor", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private static int cartography$overlayScissorY(int y) {
        return MapOverlayTarget.scissorY(y);
    }
    //?}
}
