package net.rasanovum.cartography.loaders;

//? if neoforge && >=26.1 {
/*import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterPictureInPictureRenderersEvent;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.client.gui.MapPictureInPictureRenderer;
import net.rasanovum.cartography.client.gui.MapPictureInPictureState;

@EventBusSubscriber(modid = Cartography.MOD_ID, value = Dist.CLIENT)
public final class NeoforgePictureInPictureRenderers {
    @SubscribeEvent
    public static void register(RegisterPictureInPictureRenderersEvent event) {
        event.register(MapPictureInPictureState.class, MapPictureInPictureRenderer::new);
    }
}
*///?}
