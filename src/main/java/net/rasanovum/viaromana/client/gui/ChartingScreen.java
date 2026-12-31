package net.rasanovum.viaromana.client.gui;

import static net.rasanovum.rosetta.client.gui.GuiCompat.setVisible;

import net.rasanovum.rosetta.util.ClientCompat;

import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.rasanovum.rosetta.util.TextCompat;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.core.BlockPos;
import net.rasanovum.viaromana.client.core.ChartingHandler;
import net.rasanovum.viaromana.client.data.ChartingSession;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.client.gui.elements.ActionButton;
import net.rasanovum.viaromana.client.gui.elements.AnimatedButton;
import net.rasanovum.viaromana.addons.builtin.pathedit.BuiltInPathEditActions;
import net.rasanovum.viaromana.util.PathUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import net.rasanovum.rosetta.client.gui.MouseInput;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import java.util.function.BiConsumer;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class ChartingScreen extends ParchmentScreen {
    private static final int USABLE_HEIGHT = 180;
    private static final int PADDING = 10;
    private static final int SMALL_BUTTON_SIZE = 64;
    private static final int LARGE_BUTTON_SIZE = 80;

    private static ResourceLocation texture(String name) {
        return RegistryCompat.getLocation("via_romana:textures/screens/" + name + ".png");
    }

    private static final ResourceLocation CHARTING_OVERLAY = texture("background_map_charting");

    private enum ScreenState {IDLE, CHARTING, PENDING, DELETE_APPROVAL, TUTORIAL}
    private ScreenState currentScreenState = ScreenState.IDLE;
    private int tutorialPage = 0;
    private int layoutPage = -1;
    private Language layoutLanguage;
    private List<TextLine> tutorialLines = List.of();

    private AnimatedButton severPathButton;
    private AnimatedButton deleteBranchButton;
    private AnimatedButton chartStartButton;
    private AnimatedButton chartFinishButton;
    private AnimatedButton sealApproveButton;
    private AnimatedButton sealCancelButton;
    private ActionButton cancelChartingButton;
    private ActionButton exitTutorialButton;
    private ActionButton tutorialButton;
    private ActionButton tutorialBackButton;
    private ActionButton tutorialNextButton;

    private static final int TUTORIAL_TEXT_OFFSET = 96 + PADDING * 2 + 8;
    private static final int TUTORIAL_TEXT_HEIGHT = USABLE_HEIGHT - 96 - PADDING * 4 - 16;
    private boolean isNearNode = false;
    private float currentInfrastructureQuality = 0.0f;

    public ChartingScreen(Component title) {
        super(title, 45);
    }

    @Override
    protected void init() {
        super.init();
        layoutPage = -1;
        this.createWidgets();
        this.updateNearNodeStatus();
        if (minecraft != null && minecraft.player != null && minecraft.level != null) {
            currentInfrastructureQuality = PathUtils.calculateInfrastructureQuality(minecraft.level, minecraft.player);
        }
        this.syncScreenState();
    }

    @Override
    protected void drawScreen(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        renderBackgroundTexture(guiGraphics);
        super.drawScreen(guiGraphics, mouseX, mouseY, partialTick);

        renderHeader(guiGraphics);

        if (this.currentScreenState == ScreenState.TUTORIAL) {
            renderTutorialContent(guiGraphics);
            renderComponentTooltip(guiGraphics, mouseX, mouseY);
        } else if (this.currentScreenState == ScreenState.DELETE_APPROVAL) {
            //? if >=26.1 {
            /*// In 26.1 the stratum requests blur before drawing instead of rebinding the framebuffer.
            guiGraphics.nextStratum();
            guiGraphics.blurBeforeThisStratum();
            *///?} else {
            //? if >1.21
            this.minecraft.gameRenderer.processBlurEffect(partialTick);
            this.minecraft.getMainRenderTarget().bindWrite(false);
            //?}

            GuiCompat.fillGradient(guiGraphics, 0, 0, this.width, this.height, 0x80000000, 0x80000000);

            renderApprovalText(guiGraphics);

            withSealButtonsVisible(() -> {
                GuiCompat.renderWidget(sealApproveButton, guiGraphics, mouseX, mouseY, partialTick);
                GuiCompat.renderWidget(sealCancelButton, guiGraphics, mouseX, mouseY, partialTick);
                return false;
            });
        }

    }

    private void renderBackgroundTexture(GuiGraphics guiGraphics) {
        GuiCompat.enableBlend();
        renderPanel(guiGraphics);
        if (this.currentScreenState == ScreenState.CHARTING) renderPanelTexture(guiGraphics, CHARTING_OVERLAY);
        GuiCompat.disableBlend();
    }

    private void renderHeader(GuiGraphics guiGraphics) {
        Component statusMessage = Component.translatable(switch (currentScreenState) {
            case CHARTING -> "gui.viaromana.charting_in_progress";
            case PENDING -> "gui.viaromana.charting_pending";
            case TUTORIAL -> "gui.viaromana.tutorial_title";
            default -> "gui.viaromana.charting_map";
        });
        int barY = panelY + PADDING + 40;
        int barColor = 0xFF3C1E00;
        int textWidth = this.font.width(statusMessage);
        int textX = centeredX(textWidth);
        int textY = barY - this.font.lineHeight / 2 + 1;
        int barPadding = 6;

        GuiCompat.fill(guiGraphics, usableX, barY, textX - barPadding, barY + 1, barColor);
        GuiCompat.fill(guiGraphics, textX + textWidth + barPadding, barY, usableX + USABLE_WIDTH, barY + 1, barColor);
        GuiCompat.drawString(guiGraphics, this.font, statusMessage, textX, textY, barColor, false);
    }

    private void renderApprovalText(GuiGraphics guiGraphics) {
        Component messageComponent = Component.translatable("gui.viaromana.delete_branch_confirmation");
        int textY = usableY + (USABLE_HEIGHT - LARGE_BUTTON_SIZE - PADDING - 48) / 2;
        renderCenteredText(guiGraphics, centeredLayout(messageComponent, textY, USABLE_WIDTH + 80, 1.5f), 1.5f, 0xFFFFFFFF);
    }

    private void renderTutorialContent(GuiGraphics guiGraphics) {
        if (tutorialPage < 0 || tutorialPage > 7) return;
        ResourceLocation tutorialImage = texture("tutorial_" + (tutorialPage + 1));

        GuiCompat.blit(guiGraphics, tutorialImage, centeredX(200), usableY + PADDING,
                0, 0, 200, 120, 200, 120, GuiCompat.argb(1f, 1f, 1f, 0.75f));

        if (layoutPage != tutorialPage || layoutLanguage != Language.getInstance()) {
            int centerY = usableY + TUTORIAL_TEXT_OFFSET + TUTORIAL_TEXT_HEIGHT / 2;
            tutorialLines = centeredLayout(getTutorialMessage(), centerY, USABLE_WIDTH - PADDING, 1f);
            layoutPage = tutorialPage;
            layoutLanguage = Language.getInstance();
        }
        renderCenteredText(guiGraphics, tutorialLines, 1f, 0xFF3C1E00);
    }

    private void renderCenteredText(GuiGraphics guiGraphics, List<TextLine> lines, float scale, int color) {
        GuiCompat.pushPose(guiGraphics);
        GuiCompat.scale(guiGraphics, scale, scale);

        for (TextLine line : lines) {
            GuiCompat.drawString(guiGraphics, font, line.text(), line.x(), line.y(), color, false);
        }

        GuiCompat.popPose(guiGraphics);
    }
    
    private void renderComponentTooltip(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        int topY = usableY + TUTORIAL_TEXT_OFFSET;
        if (mouseX < usableX || mouseX >= usableX + USABLE_WIDTH
                || mouseY < topY || mouseY >= topY + TUTORIAL_TEXT_HEIGHT) return;
        Style style = getStyleAt(mouseX, mouseY);
        if (style != null && style.getHoverEvent() != null) {
            GuiCompat.renderComponentHoverEffect(guiGraphics, font, style, mouseX, mouseY);
        }
    }

    private record TextLine(FormattedCharSequence text, int x, int y, int width) {}

    private List<TextLine> centeredLayout(Component text, int centerY, int maxWidth, float scale) {
        List<FormattedCharSequence> lines = font.split(text, (int) (maxWidth / scale));
        int spacing = font.lineHeight + 1;
        int startY = (int) (centerY / scale - (lines.size() * spacing - 1) / 2f);
        int centerX = (int) ((usableX + USABLE_WIDTH / 2f) / scale);
        List<TextLine> layout = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            FormattedCharSequence line = lines.get(i);
            int width = font.width(line);
            layout.add(new TextLine(line, centerX - width / 2, startY + i * spacing, width));
        }
        return layout;
    }

    private Style getStyleAt(double mouseX, double mouseY) {
        for (TextLine line : tutorialLines) {
            if (mouseY >= line.y() && mouseY < line.y() + font.lineHeight
                    && mouseX >= line.x() && mouseX < line.x() + line.width()) {
                //? if >=26.1 {
                /*float[] x = {line.x()};
                Style[] hit = {null};
                line.text().accept((index, style, codePoint) -> {
                    x[0] += font.getSplitter().stringWidth(FormattedCharSequence.codepoint(codePoint, style));
                    if (mouseX < x[0]) hit[0] = style;
                    return hit[0] == null;
                });
                return hit[0];
                *///?} else {
                return font.getSplitter().componentStyleAtWidth(line.text(), (int) (mouseX - line.x()));
                //?}
            }
        }
        return null;
    }

    private Component getTutorialMessage() {
        if (tutorialPage != 1) return Component.translatable("gui.viaromana.tutorial_page_" + (tutorialPage + 1));
        Component infrastructureTerm = Component.translatable("gui.viaromana.tutorial_infrastructure_term")
                .setStyle(Style.EMPTY.withHoverEvent(TextCompat.showText(Component.translatable(
                        "gui.viaromana.tooltip.infrastructure"))).withUnderlined(true));
        return tooltipFromPlaceholder(I18n.get("gui.viaromana.tutorial_page_2", PathUtils.requiredInfrastructureBlocks()), infrastructureTerm);
    }

    private static Component tooltipFromPlaceholder(String rawString, Component styledTerm) {
        String[] parts = rawString.split("!", 2);

        return parts.length == 2
                ? Component.literal(parts[0]).append(styledTerm).append(Component.literal(parts[1]))
                : Component.literal(rawString);
    }


    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        if (this.currentScreenState == ScreenState.DELETE_APPROVAL) {
            withSealButtonsVisible(() -> {
                sealApproveButton.mouseMoved(mouseX, mouseY);
                sealCancelButton.mouseMoved(mouseX, mouseY);
                return false;
            });
        }
        super.mouseMoved(mouseX, mouseY);
    }

    @Override
    protected boolean onMouseClick(MouseInput input, BooleanSupplier next) {
        if (currentScreenState == ScreenState.DELETE_APPROVAL && input.button() == 0
                && withSealButtonsVisible(() -> input.click(sealApproveButton) || input.click(sealCancelButton))) return true;
        if (input.button() == 1) {
            ClientCompat.setScreen(Objects.requireNonNull(minecraft), null);
            return true;
        }
        return next.getAsBoolean();
    }

    private void sendPathEdit(BuiltInPathEditActions.Operation operation) {
        ChartingHandler.editPath(operation);
        ClientCompat.setScreen(Objects.requireNonNull(minecraft), null);
    }
    
    private boolean withSealButtonsVisible(BooleanSupplier action) {
        setVisible(sealApproveButton, true);
        setVisible(sealCancelButton, true);
        try {
            return action.getAsBoolean();
        } finally {
            setVisible(sealApproveButton, false);
            setVisible(sealCancelButton, false);
        }
    }

    private void updateNearNodeStatus() {
        if (minecraft == null || minecraft.player == null) return;
        double utilityDistance = ViaRomanaConfig.node_utility_distance;
        BlockPos playerPos = minecraft.player.blockPosition();
        ClientGraphContext ctx = ClientGraphContext.getInstance();
        PathGraph graph = PathNetwork.TYPE.client();
        isNearNode = graph.nearest(playerPos.asLong(), utilityDistance,
                node -> graph.canEditNode(minecraft.player, node.getPos())).isPresent()
                || ctx.getCharting().getNearestCommitNode(playerPos, utilityDistance).isPresent();
    }

    private void setState(ScreenState newState) {
        this.currentScreenState = newState;
        this.updateWidgetStates();
    }

    @Override
    public void tick() {
        super.tick();
        if (currentScreenState == ScreenState.PENDING && !ClientGraphContext.getInstance().getCharting().isPending()) {
            updateNearNodeStatus();
            syncScreenState();
        }
    }

    private void syncScreenState() {
        if (currentScreenState != ScreenState.DELETE_APPROVAL && currentScreenState != ScreenState.TUTORIAL) {
            ChartingSession charting = ClientGraphContext.getInstance().getCharting();
            currentScreenState = charting.isPending() ? ScreenState.PENDING
                    : charting.isActive() ? ScreenState.CHARTING : ScreenState.IDLE;
        }
        updateWidgetStates();
    }

    private void updateWidgetStates() {
        boolean isIdle = currentScreenState == ScreenState.IDLE;
        boolean isCharting = currentScreenState == ScreenState.CHARTING;
        boolean isApproving = currentScreenState == ScreenState.DELETE_APPROVAL;
        boolean isTutorial = currentScreenState == ScreenState.TUTORIAL;

        for (AnimatedButton button : List.of(severPathButton, deleteBranchButton)) {
            setVisible(button, !isTutorial);
            button.setFrozen(isApproving);
            button.setDisabled(!isIdle || !isNearNode);
        }
        setVisible(chartStartButton, isIdle || isApproving);
        setVisible(chartFinishButton, isCharting || currentScreenState == ScreenState.PENDING);
        setVisible(sealApproveButton, false);
        setVisible(sealCancelButton, false);
        setVisible(cancelChartingButton, isCharting);
        setVisible(exitTutorialButton, isTutorial);
        setVisible(tutorialButton, isIdle);
        setVisible(tutorialBackButton, isTutorial && tutorialPage > 0);
        setVisible(tutorialNextButton, isTutorial && tutorialPage < 7);
        
        ChartingSession charting = ClientGraphContext.getInstance().getCharting();
        boolean hasNodes = charting.hasEnoughNodes();
        boolean inReach = minecraft == null || minecraft.player == null || charting.isWithinFinishReach(minecraft.player);

        chartStartButton.setFrozen(isApproving);
        boolean sufficient = currentInfrastructureQuality >= ViaRomanaConfig.path_quality_threshold;
        chartStartButton.setDisabled(!isIdle || !sufficient);
        chartFinishButton.setDisabled(!isCharting || !hasNodes || !inReach);

        updateTooltips(hasNodes && !inReach, sufficient);
    }

    private void updateTooltips(boolean tooFarToFinish, boolean sufficient) {
        Component distance = !isNearNode
                ? Component.translatable("gui.viaromana.node_distance_tooltip", ViaRomanaConfig.node_utility_distance) : null;
        boolean charting = currentScreenState == ScreenState.CHARTING || currentScreenState == ScreenState.PENDING;
        severPathButton.setTooltips(Component.translatable("gui.viaromana.sever_path_tooltip"),
                charting ? Component.translatable("gui.viaromana.sever_path_disabled_charting") : distance);
        deleteBranchButton.setTooltips(Component.translatable("gui.viaromana.delete_branch_tooltip"),
                charting ? Component.translatable("gui.viaromana.delete_branch_disabled_charting") : distance);

        Component insufficient = sufficient ? null : PathUtils.insufficientInfrastructureMessage(currentInfrastructureQuality);
        chartStartButton.setTooltips(Component.translatable(!isNearNode
                ? "gui.viaromana.chart_start_tooltip" : "gui.viaromana.chart_continue_tooltip"), insufficient);

        Component finishDisabled = tooFarToFinish
                ? Component.translatable("message.via_romana.too_far_from_node_message") : null;
        chartFinishButton.setTooltips(Component.translatable(!isNearNode
                ? "gui.viaromana.message.via_romana.finish_charting_tooltip"
                : "gui.viaromana.message.via_romana.finish_charting_nearby_tooltip"), finishDisabled);
    }

    private void createWidgets() {
        int largeX = centeredX(LARGE_BUTTON_SIZE);
        int largeY = usableY + USABLE_HEIGHT - LARGE_BUTTON_SIZE - PADDING;
        severPathButton = chartButton(usableX + PADDING, usableY + PADDING, SMALL_BUTTON_SIZE,
                "sever_path_button",
                "chart_sever", "entity.sheep.shear", 7, 6, 6, 6,
                () -> sendPathEdit(BuiltInPathEditActions.Operation.SEVER_NEAREST_NODE));
        deleteBranchButton = chartButton(rightX(SMALL_BUTTON_SIZE, PADDING), usableY + PADDING, SMALL_BUTTON_SIZE,
                "remove_branch_button",
                "chart_delete_branch", "item.flintandsteel.use", 12, 11, 11, 9,
                () -> setState(ScreenState.DELETE_APPROVAL));
        chartStartButton = chartButton(largeX, largeY, LARGE_BUTTON_SIZE,
                "message.via_romana.start_charting_button",
                "chart_start", "item.book.page_turn", 18, 5, 6, 5,
                () -> chartAction(ChartingHandler::start));
        chartFinishButton = chartButton(largeX, largeY, LARGE_BUTTON_SIZE,
                "message.via_romana.finish_charting_button",
                "chart_finish", "item.book.page_turn", 7, 6, 6, 6,
                () -> chartAction(ChartingHandler::finish));
        sealApproveButton = seal(true, "seal_approve", "block.fire.ambient",
                () -> sendPathEdit(BuiltInPathEditActions.Operation.REMOVE_BRANCH));
        sealCancelButton = seal(false, "seal_cancel", "block.fire.extinguish", () -> setState(ScreenState.IDLE));
        cancelChartingButton = rightFooter(60, 11, "cancel_button", "message.via_romana.cancel_charting_tooltip",
                "element_cancel", () -> chartAction((level, player) -> ChartingHandler.cancel(level, player, true)));
        exitTutorialButton = rightFooter(60, 11, "exit_tutorial_button", "exit_tutorial_tooltip",
                "element_return", () -> {
                    setState(ScreenState.IDLE);
                    tutorialPage = 0;
                });
        tutorialButton = rightFooter(62, 9, "tutorial_title", "tutorial_tooltip",
                "element_tutorial", () -> setState(ScreenState.TUTORIAL));
        tutorialBackButton = iconFooter(usableX + PADDING + 76, "element_back", () -> changeTutorialPage(-1));
        tutorialNextButton = iconFooter(usableX + PADDING + 117, "element_next", () -> changeTutorialPage(1));
    }

    private AnimatedButton chartButton(int x, int y, int size, String label,
            String textureName, String sound,
            int frames, int initialEnd, int loopStart, int offStart, Runnable action) {
        return addRenderableWidget(new AnimatedButton(x, y, size, Component.translatable("gui.viaromana." + label),
                Component.empty(), action, texture(textureName + "_frame"),
                new AnimatedButton.Animation(texture(textureName + "_tile"), frames, initialEnd, loopStart, offStart),
                RegistryCompat.getLocation("minecraft:" + sound), true, 1f)
                .setLabelBounds(usableX + 4, usableX + USABLE_WIDTH - 4));
    }

    private AnimatedButton seal(boolean approve, String image, String sound, Runnable action) {
        int x = usableX + USABLE_WIDTH / 2 + (approve ? -LARGE_BUTTON_SIZE - 10 : 10);
        int y = usableY + USABLE_HEIGHT - LARGE_BUTTON_SIZE - PADDING - 48;
        return addRenderableWidget(new AnimatedButton(x, y, LARGE_BUTTON_SIZE,
                Component.translatable("gui.viaromana." + (approve ? "confirm_button" : "cancel_button")),
                Component.translatable("gui.viaromana." + (approve ? "approve_deleting" : "cancel_deleting")),
                action, texture(image), null, RegistryCompat.getLocation("minecraft:" + sound), true, 1.2f)
                .setLabelBounds(usableX + 4, usableX + USABLE_WIDTH - 4));
    }

    private ActionButton rightFooter(int minWidth, int iconAdvance, String label, String tooltip, String image, Runnable action) {
        Component text = Component.translatable("gui.viaromana." + label);
        int width = Math.max(minWidth, ActionButton.preferredWidth(font, text, iconAdvance));
        return addRenderableWidget(new ActionButton(rightX(width, 0), usableY + USABLE_HEIGHT - ACTION_HEIGHT - PADDING,
                width, ACTION_HEIGHT, text, Component.translatable("gui.viaromana." + tooltip), action, texture(image), iconAdvance));
    }

    private ActionButton iconFooter(int x, String image, Runnable action) {
        return addRenderableWidget(new ActionButton(x, usableY + USABLE_HEIGHT - ACTION_HEIGHT - PADDING,
                20, ACTION_HEIGHT, Component.empty(), null, action, texture(image)));
    }

    private void chartAction(BiConsumer<ClientLevel, LocalPlayer> action) {
        if (minecraft.player != null) action.accept(minecraft.level, minecraft.player);
        ClientCompat.setScreen(minecraft, null);
    }

    private void changeTutorialPage(int change) {
        tutorialPage = Math.max(0, Math.min(7, tutorialPage + change));
        updateWidgetStates();
    }
}
