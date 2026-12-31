package net.rasanovum.viaromana.mixins.client;

//? if >=26.2 {
/*import net.minecraft.client.gui.Hud;
*///?} else {
import net.minecraft.client.gui.Gui;
//?}
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.viaromana.client.render.LinkIndicationHandler;
import org.spongepowered.asm.mixin.Mixin;
//? if >=26.1 {
/*//? if >=26.4 {
import net.minecraft.client.gui.GuiPipeline;
//?} else {
import com.mojang.blaze3d.pipeline.RenderPipeline;
//?}
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.injection.Redirect;
*///?}
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

//? if >=26.2 {
/*@Mixin(Hud.class)
*///?} else {
@Mixin(Gui.class)
//?}
public class InGameHudMixin {
    //? if >=26.1 {
    /*@Inject(method = "extractCrosshair", at = @At("HEAD"), cancellable = true)
    *///?} else {
    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    //?}
    private void viaromana_cancelCrosshair(CallbackInfo ci) {
        if (LinkIndicationHandler.getCrosshairAlpha() <= 0.01f) ci.cancel();
    }

    //? if >=26.1 {
    /*//? if >=26.4 {
    @Redirect(method = "extractCrosshair", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lnet/minecraft/client/gui/GuiPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
    private void viaromana_drawCrosshair(GuiGraphics graphics, GuiPipeline pipeline, ResourceLocation sprite,
                                         int x, int y, int width, int height) {
    //?} else if >=26.3 {
    @Redirect(method = "extractCrosshair", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
    private void viaromana_drawCrosshair(GuiGraphics graphics, RenderPipeline pipeline, ResourceLocation sprite,
                                         int x, int y, int width, int height) {
    //?} else {
    @Redirect(method = "extractCrosshair", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
    private void viaromana_drawCrosshair(GuiGraphics graphics, RenderPipeline pipeline, ResourceLocation sprite,
                                         int x, int y, int width, int height) {
    //?}
        // Vanilla's invert blend uses source RGB for both factors.
        float alpha = LinkIndicationHandler.getCrosshairAlpha();
        graphics.blitSprite(pipeline, sprite, x, y, width, height, GuiCompat.argb(alpha, alpha, alpha, 1f));
    }
    *///?} else {
    //? if >1.21 {
    @Inject(method = "renderCrosshair", at = @At(value = "INVOKE", ordinal = 0, target = "Lnet/minecraft/client/gui/GuiGraphics;blitSprite(Lnet/minecraft/resources/ResourceLocation;IIII)V"))
    //?} else if <1.20 {
    /*@Inject(method = "renderCrosshair", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;blit(Lcom/mojang/blaze3d/vertex/PoseStack;IIIIII)V"))
    *///?} else {
    /*@Inject(method = "renderCrosshair", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphics;blit(Lnet/minecraft/resources/ResourceLocation;IIIIII)V"))
    *///?}
    private void viaromana_preDrawCrosshair(CallbackInfo ci) {
        float alpha = LinkIndicationHandler.getCrosshairAlpha();
        if (alpha < 1.0f) {
            //? if >1.21 {
            GuiCompat.setShaderColor(alpha, alpha, alpha, 1.0f);
            //?} else {
            /*GuiCompat.setShaderColor(1.0f, 1.0f, 1.0f, alpha);
            GuiCompat.enableBlend();
            GuiCompat.defaultBlendFunc();
            *///?}
        }
    }

    //? if >1.21 {
    @Inject(method = "renderCrosshair", at = @At(value = "INVOKE", ordinal = 0, shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/gui/GuiGraphics;blitSprite(Lnet/minecraft/resources/ResourceLocation;IIII)V"))
    //?} else {
    /*@Inject(method = "renderCrosshair", at = @At("RETURN"))
    *///?}
    private void viaromana_resetCrosshairAlpha(CallbackInfo ci) {
        GuiCompat.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        //? if <=1.21
        /*GuiCompat.defaultBlendFunc();*/
    }
    //?}
}
