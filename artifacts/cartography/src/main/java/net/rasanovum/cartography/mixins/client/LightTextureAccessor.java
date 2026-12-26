package net.rasanovum.cartography.mixins.client;

import org.spongepowered.asm.mixin.Mixin;
//? if <26.1 {
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.gen.Accessor;
//?} else {
/*import net.minecraft.client.Minecraft;
*///?}

//? if <26.1 {
@Mixin(LightTexture.class)
public interface LightTextureAccessor {
    @Accessor("lightPixels")
    NativeImage cartography$getLightPixels();
}
//?} else {
/*@Mixin(Minecraft.class)
public interface LightTextureAccessor {
}
*///?}
