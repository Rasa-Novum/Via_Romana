package net.rasanovum.viaromana.client.gui.elements;

import net.rasanovum.rosetta.client.gui.MouseInput;
import java.util.function.BooleanSupplier;
import net.rasanovum.rosetta.client.gui.GuiCompat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.rasanovum.rosetta.client.gui.CompatAbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.rasanovum.viaromana.client.gui.GuiConstants;

public class AnimatedButton extends CompatAbstractButton {

    private final Runnable onPress;
    private final ResourceLocation image;
    private final AnimationController animationController;
    private final boolean fixedTooltipPosition;
    private final float hoverBrightness;
    private boolean isPressed = false;

    @Nullable
    private final ResourceLocation soundEffectLocation;

    private Component tooltipComponent;
    @Nullable
    private Component disabledTooltipComponent;
    private boolean frozen = false;
    private int labelMinX = Integer.MIN_VALUE;
    private int labelMaxX = Integer.MAX_VALUE;

    public AnimatedButton(int x, int y, int size, Component message, Component tooltip, Runnable onPress,
            ResourceLocation image, @Nullable Animation animation, @Nullable ResourceLocation sound,
            boolean fixedTooltipPosition, float hoverBrightness) {
        super(x, y, size, size, message);
        this.onPress = onPress;
        this.image = image;
        this.tooltipComponent = tooltip;
        this.fixedTooltipPosition = fixedTooltipPosition;
        this.animationController = animation == null ? null : new AnimationController(animation);
        this.hoverBrightness = hoverBrightness;
        this.soundEffectLocation = sound;
        updateTooltip();
    }

    public void setDisabled(boolean disabled) {
        this.active = !disabled;
        updateTooltip();
    }

    public void setFrozen(boolean frozen) {
        this.frozen = frozen;
        updateTooltip();
    }

    public void setTooltips(Component tooltip, @Nullable Component disabledTooltip) {
        this.tooltipComponent = tooltip;
        this.disabledTooltipComponent = disabledTooltip;
        updateTooltip();
    }

    public AnimatedButton setLabelBounds(int minX, int maxX) {
        this.labelMinX = minX;
        this.labelMaxX = maxX;
        return this;
    }

    @Override
    public void onPress() {
        if (this.active && !this.frozen && this.onPress != null) this.onPress.run();
    }

    @Override
    protected boolean onMouseClick(MouseInput input, BooleanSupplier next) {
        if (this.frozen) return false;
        boolean result = next.getAsBoolean();
        if (result) this.isPressed = true;
        return result;
    }

    @Override
    protected boolean onMouseRelease(MouseInput input, BooleanSupplier next) {
        if (this.frozen) return false;
        boolean result = next.getAsBoolean();
        this.isPressed = false;
        return result;
    }

    @Override
    protected void drawWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (!this.visible) return;

        if (!frozen && animationController != null) animationController.update(isHovered());

        renderButtonImage(guiGraphics);
        GuiCompat.nextStratum(guiGraphics);
        renderButtonText(guiGraphics);

        if (!this.frozen) renderFixedTooltip(guiGraphics);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        this.defaultButtonNarrationText(narrationElementOutput);
    }

    @Override
    protected void onMouseActivate(Runnable next) {
        this.playDownSound(Minecraft.getInstance().getSoundManager());
        next.run();
    }

    @Override
    public void playDownSound(SoundManager soundManager) {
        if (this.soundEffectLocation != null) {
            SoundEvent soundEvent = SoundEvent.createVariableRangeEvent(this.soundEffectLocation);
            soundManager.play(SimpleSoundInstance.forUI(soundEvent, 1.0F));
        } else {
            super.playDownSound(soundManager);
        }
    }

    private void renderButtonImage(GuiGraphics guiGraphics) {
        int frame = animationController == null ? -1 : animationController.frame();
        int imageSize = width;
        ResourceLocation texture = frame < 0 ? image : animationController.animation.texture();
        int textureHeight = frame < 0 ? imageSize : animationController.animation.frames() * imageSize;
        float brightness = !active ? 0.5f : !isPressed && isHovered() ? hoverBrightness : 1.0f;
        GuiCompat.blit(guiGraphics, texture, getX(), getY(), 0, Math.max(0, frame) * imageSize,
                imageSize, imageSize, imageSize, textureHeight,
                GuiCompat.argb(brightness, brightness, brightness, active ? 1f : 0.5f));
    }

    private void renderButtonText(GuiGraphics guiGraphics) {
        if (getMessage().getString().isEmpty()) return;
        Font font = Minecraft.getInstance().font;
        int textWidth = font.width(this.getMessage());
        int textX = this.getX() + (this.width - textWidth) / 2;
        if (labelMinX <= labelMaxX - textWidth) {
            textX = Math.max(labelMinX, Math.min(labelMaxX - textWidth, textX));
        }
        int textY = this.getY() + this.height - font.lineHeight - 2;

        int textColor = this.active ? 0xFFFFFF : GuiConstants.TEXT_COLOR_DISABLED;
        int strokeColor = this.active ? 0x000000 : GuiConstants.BORDER_COLOR_PRIMARY;

        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (dx != 0 || dy != 0) {
                    GuiCompat.drawWidgetString(guiGraphics, this, font, this.getMessage(), textX + dx, textY + dy, strokeColor, false);
                }
            }
        }
        GuiCompat.drawWidgetString(guiGraphics, this, font, this.getMessage(), textX, textY, textColor, false);
    }

    private void renderFixedTooltip(GuiGraphics guiGraphics) {
        if (!isHovered() || !fixedTooltipPosition) return;
        Component tooltip = getActiveTooltip();
        if (tooltip == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        int screenHeight = minecraft.getWindow().getGuiScaledHeight();
        int x = (minecraft.getWindow().getGuiScaledWidth() - minecraft.font.width(tooltip)) / 2 - 12;
        int y = screenHeight - (((screenHeight - 256) / 2 + 30) / 2) + 7;
        GuiCompat.scheduleTooltip(guiGraphics, minecraft.font, tooltip, x, y);
    }

    private void updateTooltip() {
        if (fixedTooltipPosition) return;
        Component tooltip = frozen ? null : getActiveTooltip();
        super.setTooltip(tooltip == null ? null : Tooltip.create(tooltip));
    }

    @Nullable
    private Component getActiveTooltip() {
        return !this.active && this.disabledTooltipComponent != null ? this.disabledTooltipComponent : this.tooltipComponent;
    }

    public record Animation(ResourceLocation texture, int frames, int initialEnd, int loopStart, int offStart) {}

    private static class AnimationController {
        private enum State {IDLE, INITIAL, LOOP, OFF}

        private final Animation animation;
        private State state = State.IDLE;
        private boolean wasHovered;
        private long startTime;

        AnimationController(Animation animation) { this.animation = animation; }

        void update(boolean hovered) {
            if (hovered == wasHovered) return;
            start(hovered ? State.INITIAL : State.OFF);
            wasHovered = hovered;
        }

        private void start(State next) {
            state = next;
            startTime = Objects.requireNonNull(Minecraft.getInstance().level).getGameTime();
        }

        int frame() {
            if (state == State.IDLE) return -1;
            int elapsed = (int) (Objects.requireNonNull(Minecraft.getInstance().level).getGameTime() - startTime);
            return switch (state) {
                case INITIAL -> {
                    if (elapsed > animation.initialEnd()) start(State.LOOP);
                    yield Math.min(elapsed, animation.initialEnd());
                }
                case LOOP -> animation.loopStart() + elapsed % (animation.frames() - animation.loopStart());
                case OFF -> {
                    if (elapsed > animation.offStart()) state = State.IDLE;
                    yield Math.max(0, animation.offStart() - elapsed);
                }
                default -> -1;
            };
        }
    }
}
