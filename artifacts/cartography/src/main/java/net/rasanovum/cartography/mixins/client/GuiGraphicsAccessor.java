package net.rasanovum.cartography.mixins.client;

import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
//? if >=26.1 {
/*import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.gen.Accessor;
*///?}

@Mixin(GuiGraphics.class)
public interface GuiGraphicsAccessor {
    //? if >=26.1
    /*@Accessor("guiRenderState") GuiRenderState cartography$getGuiRenderState();*/
}
