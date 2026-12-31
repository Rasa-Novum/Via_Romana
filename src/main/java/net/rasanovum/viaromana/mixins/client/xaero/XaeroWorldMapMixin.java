package net.rasanovum.viaromana.mixins.client.xaero;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.rasanovum.viaromana.client.integration.xaero.XaeroMapOverlayRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
@Mixin(targets = "xaero.map.gui.GuiMap")
public abstract class XaeroWorldMapMixin {
    @Shadow(remap = false)
    private double scale;

    @Shadow(remap = false)
    private double cameraX;

    @Shadow(remap = false)
    private double cameraZ;

    @Inject(
            //? if >=26.1 {
            /*method = "extractRenderState",
            *///?} else if forge && <1.20 {
            /*// The legacy Forge compile dependency lacks XaeroLib's ScreenBase, so the AP cannot trace the override.
            method = {"render", "m_6305_"},
            remap = false,
            *///?} else if forge {
            /*method = {"render", "m_88315_"},
            remap = false,
            *///?} else {
            method = "render",
            //?}
            at = @At(
                    value = "INVOKE",
                    target = "Lxaero/map/element/MapElementRenderHandler;render",
                    remap = false
            ),
            require = 0
    )
    //? if >=26.4 {
    /*private void viaRomana$renderPaths(GuiGraphics guiGraphics, CallbackInfo ci) {
    *///?} else {
    private void viaRomana$renderPaths(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
    //?}
        XaeroMapOverlayRenderer.renderWorldMap((Screen) (Object) this, guiGraphics, scale, cameraX, cameraZ);
    }

}
