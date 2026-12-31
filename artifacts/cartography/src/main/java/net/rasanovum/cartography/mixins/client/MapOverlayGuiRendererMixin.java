package net.rasanovum.cartography.mixins.client;

import org.spongepowered.asm.mixin.Mixin;
//? if >=26.1 {
/*import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.WindowRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.rasanovum.cartography.client.gui.MapOverlayTarget;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
//? if >=26.2 {
import net.minecraft.client.renderer.GameRenderer;
//?} else {
import net.minecraft.client.Minecraft;
//?}

@Mixin(GuiRenderer.class)
abstract class MapOverlayGuiRendererMixin implements MapOverlayTarget.GuiTarget {
    @Shadow @Final @Mutable private GuiRenderState renderState;
    @Unique private RenderTarget cartography$target;
    @Unique private WindowRenderState cartography$window;

    @Override
    public void cartography$setTarget(RenderTarget target, WindowRenderState window, GuiRenderState state) {
        cartography$target = target;
        cartography$window = window;
        renderState = state;
    }

    //? if >=26.4 {
    @Redirect(method = {"draw", "tryEnableScissor"}, at = @At(value = "FIELD",
    //?} else {
    @Redirect(method = {"draw", "enableScissor"}, at = @At(value = "FIELD",
    //?}
            target = "Lnet/minecraft/client/renderer/state/GameRenderState;windowRenderState:Lnet/minecraft/client/renderer/state/WindowRenderState;"))
    private WindowRenderState cartography$window(GameRenderState state) {
        return cartography$window == null ? state.windowRenderState : cartography$window;
    }

    //? if >=26.2 {
    @Redirect(method = "draw", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;mainRenderTarget()Lcom/mojang/blaze3d/pipeline/RenderTarget;"))
    private RenderTarget cartography$target(GameRenderer renderer) {
        return cartography$target == null ? renderer.mainRenderTarget() : cartography$target;
    }
    //?} else {
    @Redirect(method = "draw", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;getMainRenderTarget()Lcom/mojang/blaze3d/pipeline/RenderTarget;"))
    private RenderTarget cartography$target(Minecraft minecraft) {
        return cartography$target == null ? minecraft.getMainRenderTarget() : cartography$target;
    }
    //?}
}
*///?} else {
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "net.minecraft.client.gui.render.GuiRenderer", remap = false)
abstract class MapOverlayGuiRendererMixin {}
//?}
