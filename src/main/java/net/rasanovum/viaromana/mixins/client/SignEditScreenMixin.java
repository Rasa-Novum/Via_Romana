package net.rasanovum.viaromana.mixins.client;

import net.minecraft.client.gui.components.Button;
//? if >=26.4 {
/*import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.layouts.LinearLayout;
import org.spongepowered.asm.mixin.injection.ModifyArg;
*///?}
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
import org.spongepowered.asm.mixin.Unique;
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

    //? if >=26.4 {
    /*@Shadow @Final private HeaderAndFooterLayout layout;

    @ModifyArg(method = "init", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/layouts/HeaderAndFooterLayout;addToFooter(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;"))
    private LayoutElement viaromana_signFooter(LayoutElement done) {
        Button link = SignEditHelper.createLinkButton(this, sign.getBlockPos(), 0);
        if (link == null) return done;

        // Keep Done at its vanilla bottom inset while the layout handles resizing.
        link.setSize(done.getWidth(), done.getHeight());
        int gap = 4 + viaromana_signCopySpace();
        layout.setFooterHeight(HeaderAndFooterLayout.DEFAULT_HEADER_AND_FOOTER_HEIGHT + link.getHeight() + gap);
        LinearLayout buttons = LinearLayout.vertical().spacing(gap);
        buttons.addChild(link);
        buttons.addChild(done);
        return buttons;
    }
    *///?} else {
    @Inject(method = "init", at = @At("TAIL"))
    private void viaromana_onInit(CallbackInfo ci) {
        //? if <1.20 {
        /*GuiCompat.moveWidget(
                this, net.minecraft.network.chat.CommonComponents.GUI_DONE, height / 4 + 144);
        *///?}
        Button linkButton = SignEditHelper.createLinkButton(this, sign.getBlockPos(), -viaromana_signCopySpace());
        if (linkButton != null) {
            this.addRenderableWidget(linkButton);
        }
    }
    //?}

    @Unique
    private static int viaromana_signCopySpace() {
        return Platform.INSTANCE.isModLoaded("signcopy") ? 26 : 0;
    }
}
