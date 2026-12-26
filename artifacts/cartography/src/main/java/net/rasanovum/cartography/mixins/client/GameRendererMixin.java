package net.rasanovum.cartography.mixins.client;

import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
//? if >=26.1 && fabric {
/*import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.rasanovum.cartography.client.gui.MapPictureInPictureRenderer;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.ArrayList;
import java.util.List;
*///?}

@Mixin(GameRenderer.class)
public class GameRendererMixin {
    //? if >=26.1 && fabric {
    /*@ModifyArg(
            method = "<init>",
            //? if >=26.2 {
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;<init>(Lnet/minecraft/client/renderer/state/gui/GuiRenderState;Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;Ljava/util/List;)V"),
            index = 2
            //?} else {
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;<init>(Lnet/minecraft/client/renderer/state/gui/GuiRenderState;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;Ljava/util/List;)V"),
            index = 4
            //?}
    )
    private List<PictureInPictureRenderer<?>> cartography$registerMapRenderer(List<PictureInPictureRenderer<?>> renderers) {
        List<PictureInPictureRenderer<?>> result = new ArrayList<>(renderers);
        //? if >=26.2 {
        result.add(new MapPictureInPictureRenderer());
        //?} else {
        result.add(new MapPictureInPictureRenderer(Minecraft.getInstance().renderBuffers().bufferSource()));
        //?}
        return result;
    }
    *///?}
}
