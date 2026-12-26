package net.rasanovum.viaromana.mixins.client;

import net.minecraft.client.Minecraft;
import net.rasanovum.cartography.client.gui.MapRenderer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.rasanovum.viaromana.core.SignInteract;
import net.rasanovum.viaromana.client.group.ClientEmblemManager;
import net.rasanovum.viaromana.client.render.ClientCursorHandler;
import java.util.concurrent.CompletableFuture;
//? if >=26.1 {
/*import com.mojang.blaze3d.platform.InputConstants;
*///?} else {
import net.minecraft.client.gui.screens.Screen;
//?}
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    @Unique
    private boolean viaromana_signAttackCancelled;

    @Inject(method = "reloadResourcePacks()Ljava/util/concurrent/CompletableFuture;", at = @At("RETURN"))
    private void viaromana_onResourceReload(CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        cir.getReturnValue().thenRunAsync(() -> {
            ClientCursorHandler.destroy();
            ClientEmblemManager.clear();
            MapRenderer.clearCache();
        }, (Minecraft) (Object) this);
    }

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void viaromana_onAttack(CallbackInfoReturnable<Boolean> cir) {
        Minecraft minecraft = (Minecraft) (Object) this;
        viaromana_signAttackCancelled = false;
        if (minecraft.player == null || minecraft.level == null || minecraft.player.isHandsBusy()) return;

        if (minecraft.hitResult instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK
                && SignInteract.clicked(minecraft.level, hit.getBlockPos(), minecraft.player,
                        viaromana_controlDown(minecraft))) {
            viaromana_signAttackCancelled = true;
            cir.setReturnValue(false);
        }
    }

    @Unique
    private static boolean viaromana_controlDown(Minecraft minecraft) {
        //? if >=26.3 {
        /*return InputConstants.isKeyDown(InputConstants.KEY_LCONTROL)
                || InputConstants.isKeyDown(InputConstants.KEY_RCONTROL);
        *///?} elif >=26.1 {
        /*return InputConstants.isKeyDown(minecraft.getWindow(), InputConstants.KEY_LCONTROL)
                || InputConstants.isKeyDown(minecraft.getWindow(), InputConstants.KEY_RCONTROL);
        *///?} else {
        return Screen.hasControlDown();
        //?}
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void viaromana_onContinueAttack(boolean leftClick, CallbackInfo ci) {
        if (!leftClick) {
            viaromana_signAttackCancelled = false;
        } else if (viaromana_signAttackCancelled) {
            ci.cancel();
        }
    }
}
