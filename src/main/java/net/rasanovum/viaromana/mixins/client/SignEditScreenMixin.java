package net.rasanovum.viaromana.mixins.client;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.loaders.Platform;
import net.rasanovum.viaromana.util.SignEditHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractSignEditScreen.class)
public abstract class SignEditScreenMixin extends Screen {
    @Shadow
    @Final
    private SignBlockEntity sign;

    protected SignEditScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void viaromana_onInit(CallbackInfo ci) {
        //? if <1.20 {
        /*GuiCompat.moveWidget(
                this, net.minecraft.network.chat.CommonComponents.GUI_DONE, height / 4 + 144);
        *///?}
        int yOffset = Platform.INSTANCE.isModLoaded("signcopy") ? -26 : 0;
        Button linkButton = SignEditHelper.createLinkButton(this, sign.getBlockPos(), yOffset);
        if (linkButton != null) {
            this.addRenderableWidget(linkButton);
        }
    }
}
