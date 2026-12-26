package net.rasanovum.viaromana.mixins.client;

import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.minecraft.world.level.block.entity.BlockEntity;
//? if <1.20 {
/*import net.mehvahdjukaar.supplementaries.client.screens.SignPostScreen;
import net.mehvahdjukaar.supplementaries.common.block.tiles.SignPostBlockTile;
*///?} else {
import net.mehvahdjukaar.supplementaries.client.screens.TextHolderEditScreen;
//?}
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.rasanovum.viaromana.util.SignEditHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

//? if <1.20 {
/*@Mixin(SignPostScreen.class)
*///?} else {
@Mixin(TextHolderEditScreen.class)
//?}
public abstract class TextHolderEditScreenMixin extends Screen {

    //? if <1.20 {
    /*@Shadow(remap = false, aliases = "tileSign")
    @Final
    private SignPostBlockTile tile;
    *///?} else {
    @Shadow(remap = false)
    @Final
    protected BlockEntity tile;
    //?}

    protected TextHolderEditScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void viaromana_textHolderInit(CallbackInfo ci) {
        //? if <1.20 {
        /*BlockEntity blockEntity = (BlockEntity) (Object) tile;
        *///?} else {
        BlockEntity blockEntity = tile;
        //?}
        Button linkButton = SignEditHelper.createLinkButton(this, blockEntity.getBlockPos(), 0);
        if (linkButton != null) {
            this.addRenderableWidget(linkButton);
            GuiCompat.moveWidget(this, CommonComponents.GUI_DONE, height / 4 + 144);
        }
    }

    //? if <1.20 {
    /*@Override
    public boolean isPauseScreen() {
        return false;
    }
    *///?}
}
