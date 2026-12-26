package net.rasanovum.cartography.client.gui;

//? if >=26.1 {
/*import net.rasanovum.rosetta.client.render.CompatPictureInPictureRenderer;
import net.rasanovum.rosetta.client.render.PictureInPictureCompat;
import com.mojang.blaze3d.vertex.PoseStack;
//? if <26.2 {
import net.minecraft.client.renderer.MultiBufferSource;
//?}

public final class MapPictureInPictureRenderer extends CompatPictureInPictureRenderer<MapPictureInPictureState> {
//? if <26.2 {
    public MapPictureInPictureRenderer(MultiBufferSource.BufferSource bufferSource) {
        super(bufferSource);
    }
//?}

    @Override
    public Class<MapPictureInPictureState> getRenderStateClass() {
        return MapPictureInPictureState.class;
    }

    @Override
    protected void render(MapPictureInPictureState state, PoseStack poseStack, PictureInPictureCompat.Targets targets) {
        state.renderer().renderPictureInPicture(state, targets);
    }

    @Override
    protected String getTextureLabel() {
        return "Cartography map";
    }
}
*///?}
