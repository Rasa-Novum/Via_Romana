package net.rasanovum.viaromana.client.gui;

import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.util.RegistryCompat;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.rasanovum.viaromana.util.SignEditHelper;
import net.minecraft.resources.ResourceLocation;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class WarpBlockScreen extends ViaRomanaScreen {
    private static final ResourceLocation WARP_BLOCK_TEXTURE = RegistryCompat.getLocation("via_romana:textures/screens/warp_block_texture.png");
    private final BlockPos blockPos;

    public WarpBlockScreen(BlockPos blockPos) {
        super(Component.translatable("gui.viaromana.warp_block.title"));
        this.blockPos = blockPos;
    }

    @Override
    protected void init() {
        super.init();
        
        Button doneButton = Button.builder(CommonComponents.GUI_DONE, button -> this.onClose())
                .bounds(this.width / 2 - 100, this.height / 4 + 144, 200, 20)
                .build();
        
        this.addRenderableWidget(doneButton);
        Button linkButton = SignEditHelper.createLinkButton(this, blockPos, 0);
        if (linkButton != null) {
            this.addRenderableWidget(linkButton);
        }
    }

    @Override
    protected void drawScreen(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        //? if >1.21
        drawWorldBackground(guiGraphics);

        Component title = this.getTitle();
        int titleWidth = this.font.width(title);
        GuiCompat.drawString(guiGraphics, this.font, title, (this.width - titleWidth) / 2, 20, 0xFFFFFF, false);

        int textureSize = 128;
        
        int drawX = (this.width - textureSize) / 2;
        int drawY = (this.height - textureSize) / 2 - 18;

        GuiCompat.blit(guiGraphics, WARP_BLOCK_TEXTURE, drawX, drawY, 0, 0, textureSize, textureSize, 128, 128);

        super.drawScreen(guiGraphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
