package net.rasanovum.cartography.mixins.client;

import org.spongepowered.asm.mixin.Mixin;
//? if <26.1 {
import com.mojang.blaze3d.platform.GlStateManager;
import net.rasanovum.cartography.client.gui.MapOverlayTarget;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GlStateManager.class, remap = false)
//?} else {
/*import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "com.mojang.blaze3d.platform.GlStateManager", remap = false)
*///?}
abstract class MapOverlayBlendMixin {
    //? if <26.1 {
    @Inject(method = "_blendFunc", at = @At("HEAD"), cancellable = true)
    private static void cartography$preserveBlendFunc(int src, int dst, CallbackInfo ci) {
        if (MapOverlayTarget.preservesCoverage()) {
            GlStateManager._blendFuncSeparate(src, dst, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            ci.cancel();
        }
    }

    @ModifyVariable(method = "_blendFuncSeparate", at = @At("HEAD"), argsOnly = true, ordinal = 2)
    private static int cartography$preserveSrcAlpha(int srcAlpha) {
        return MapOverlayTarget.preservesCoverage() ? GL11.GL_ONE : srcAlpha;
    }

    @ModifyVariable(method = "_blendFuncSeparate", at = @At("HEAD"), argsOnly = true, ordinal = 3)
    private static int cartography$preserveDstAlpha(int dstAlpha) {
        return MapOverlayTarget.preservesCoverage() ? GL11.GL_ONE_MINUS_SRC_ALPHA : dstAlpha;
    }
    //?}
}
