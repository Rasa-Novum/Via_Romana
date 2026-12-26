package net.rasanovum.viaromana.addons.builtin.destination.teleportmap;

import java.util.*;

import net.rasanovum.rosetta.network.RosettaNetwork;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.rasanovum.rosetta.client.gui.CompatScreen;
import net.rasanovum.rosetta.client.gui.MouseInput;
import java.util.function.BooleanSupplier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.client.map.MapScope;
import net.rasanovum.viaromana.client.map.MapScope.MapElement;
import net.rasanovum.viaromana.client.map.PathMapStyle;
import net.rasanovum.cartography.client.gui.MapCoordinateSystem;
import net.rasanovum.cartography.client.gui.MapOverlayContext;
import net.rasanovum.cartography.client.gui.MapRenderer;
import net.rasanovum.cartography.client.gui.MapViewport;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.cartography.client.map.MapVectorLayer;
import net.rasanovum.viaromana.api.client.travel.DestinationOption;
import net.rasanovum.viaromana.api.client.travel.DestinationPickerContext;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.client.ClientAddonRegistry;
import net.rasanovum.viaromana.client.FadeManager;
import net.rasanovum.viaromana.client.HudMessageManager;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.client.gui.GuiConstants;
import net.rasanovum.viaromana.client.gui.MapDestinationOverlay;
import net.rasanovum.viaromana.client.gui.MapViewportController;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.cartography.util.PerformanceEvent;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.viaromana.network.packets.SignValidationRequestC2S;
import net.rasanovum.viaromana.network.packets.TeleportRequestC2S;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.travel.TravelService;
import net.rasanovum.viaromana.util.EffectUtils;
//? if >=26.1 {
/*import com.mojang.blaze3d.platform.InputConstants;
*///?} else {
import org.lwjgl.glfw.GLFW;
//?}

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class TeleportMapScreen extends CompatScreen implements MapViewportController.DestinationOverlay {

    private static final MapViewportConfig MAP_VIEWPORT =
            MapViewportConfig.fitted(PathMapStyle.PARCHMENT_BACKGROUND);

    private final MapViewportController viewport;

    private final BlockPos signPos;
    private final BlockPos sourceNodePos;
    private final UUID scopeId;
    private long openedAt;
    private long scopeReadyAt;
    private long sceneReadyAt;
    private List<String> sourceLineage = List.of();
    private final Map<BlockPos, DestinationOption> destinations = new HashMap<>();
    private final Map<BlockPos, List<Component>> destinationTooltips = new HashMap<>();

    private long animationStartMillis = -1L;
    private final Map<BlockPos, Float> destinationFadeProgress = new HashMap<>();
    private final Map<UUID, Float> groupFadeProgress = new HashMap<>();
    private final Set<BlockPos> invalidatedNodes = new HashSet<>();
    private final Set<BlockPos> sentValidationRequests = new HashSet<>();
    private final Map<BlockPos, List<String>> destinationLineage = new HashMap<>();
    private final Map<UUID, MapElement.Group> groupIndex = new HashMap<>();
    private final Map<UUID, Boolean> groupSelectableCache = new HashMap<>();
    private int cachedSelectableRevealed = -1;
    private int cachedSelectableValidation = -1;
    private int validationVersion;
    private MapElement hovered;
    private List<MapElement.Group> frameBreadcrumbChain = List.of();
    private final Map<UUID, Float> haloFades = new LinkedHashMap<>();
    private final MapDestinationOverlay.HaloCache haloCache = new MapDestinationOverlay.HaloCache();
    private boolean breadcrumbsRendered;
    private FittedBreadcrumbs displayedBreadcrumbs;
    private boolean breadcrumbsInteractive;
    private final EdgePresentation breadcrumbEdge = new EdgePresentation(false);
    private final EdgePresentation fatigueEdge = new EdgePresentation(true);
    private float breadcrumbTextAlpha;
    private boolean mapVisible;
    private long lastFrameTime = -1;
    private long fatigueMessageUntil;
    private String fatigueLabel;
    private int fatigueTextY;

    private static final int DESTINATION_MARKER_SIZE = 16;
    private static final int CUTOUT_EDGE_OFFSET = 16;
    private static final float CUTOUT_PAD_X = 8.0f;
    private static final float CUTOUT_PAD_INNER = -4.0f;
    private static final float CUTOUT_RADIUS = 16.0f;
    private static final float CUTOUT_FADE_SECONDS = 0.16f;
    private static final long FATIGUE_MESSAGE_DURATION_MILLIS = 3000L;

    TeleportMapScreen(DestinationPickerContext packet, long openedAt) {
        super(Component.translatable("gui.viaromana.teleport_map.title"));
        this.signPos = packet.signPos();
        this.sourceNodePos = packet.sourceNodePos();
        this.scopeId = packet.networkId();
        this.openedAt = openedAt;

        this.viewport = new MapViewportController(MAP_VIEWPORT, DESTINATION_MARKER_SIZE, sourceNodePos, packet.networkId());
        this.viewport.setOverlay(this);

        for (DestinationOption info : packet.destinations()) {
            this.destinations.putIfAbsent(info.position(), info);
        }
    }

    private void rebuildLineageIndex() {
        destinationLineage.clear();
        groupIndex.clear();
        groupSelectableCache.clear();
        cachedSelectableRevealed = -1;
        cachedSelectableValidation = -1;
        haloCache.clear();
        for (MapElement element : viewport.scope().elements()) {
            if (element instanceof MapElement.Group group) {
                group.visitGroups(current -> {
                    groupIndex.put(current.id(), current);
                    for (MapElement.DirectDestination member : current.members()) {
                        destinationLineage.put(member.position(), current.lineageNames());
                    }
                });
            }
        }
    }

    @Override
    protected void init() {
        super.init();
        viewport.setBounds(0, 0, width, height);
        resetCutouts();
        if (PathNetwork.TYPE.ready()) refreshScope();
    }

    private boolean refreshScope() {
        MapScope previousScope = viewport.scope();
        if (!viewport.refreshScope(destinations::containsKey)) return false;
        if (previousScope != viewport.scope()) updateSourceLineage();
        if (previousScope == null || !previousScope.elements().equals(viewport.scope().elements())) {
            rebuildLineageIndex();
            destinationFadeProgress.clear();
            groupFadeProgress.clear();
        }
        if (openedAt != 0L && scopeReadyAt == 0L) scopeReadyAt = System.nanoTime();
        return true;
    }

    //? if >1.20.1 {
    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
    }
    //?} else {
    /*@Override
    public void renderBackground(GuiGraphics guiGraphics) {
    }
    *///?}

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTicks) {
        try (PerformanceEvent event = PerformanceEvent.start("map.render")) {
            mapVisible = false;
            if (minecraft == null || minecraft.player == null || !PathNetwork.TYPE.ready()) return;
            if (!refreshScope()) {
                ViaRomana.LOGGER.warn("Requested map scope {} no longer exists", scopeId);
                onClose();
                return;
            }
            long now = Util.getMillis();
            float delta = lastFrameTime == -1 ? 0.0f : Math.min(0.1f, (now - lastFrameTime) / 1000.0f);
            float normalizedProgress = lastFrameTime == -1 ? 0.0f : getAnimationProgress();
            MapViewport frame = viewport.render(guiGraphics, normalizedProgress, mouseX, mouseY, delta, () -> {
                if (openedAt != 0L && sceneReadyAt == 0L) sceneReadyAt = System.nanoTime();
                //? if >1.20.1 {
                this.renderBlurredBackground(partialTicks);
                //?}
                GuiCompat.fill(guiGraphics, 0, 0, width, height, 0xA0101010);
                if (lastFrameTime == -1) {
                    MapViewportController.playOpenSound();
                    animationStartMillis = now;
                }
                lastFrameTime = now;
                updateCutouts(now, delta);
            });
            if (frame == null) return;
            mapVisible = true;
            super.render(guiGraphics, mouseX, mouseY, partialTicks);
            if (openedAt != 0L && frame.opacity() > 0.0f) logFirstMapFrame();
        }
    }

    private void logFirstMapFrame() {
        if (ViaRomanaConfig.logging_enum == ViaRomanaConfig.LoggingEnum.DEBUG) {
            ViaRomana.LOGGER.info("Teleport map open {} (ms from picker): scope ready={}, scene ready={}, first visible frame submitted={}",
                    scopeId, (scopeReadyAt - openedAt) / 1_000_000.0, (sceneReadyAt - openedAt) / 1_000_000.0,
                    (System.nanoTime() - openedAt) / 1_000_000.0);
        }
        openedAt = 0L;
    }

    private void updateSourceLineage() {
        var group = PathNetwork.TYPE.client().getDestination(sourceNodePos.asLong())
                .map(meta -> meta.settings().group()).orElse(null);
        if (group == null) {
            sourceLineage = List.of();
            return;
        }
        List<Group> lineage = GroupStore.client().lineage(group.id());
        sourceLineage = lineage.isEmpty() ? List.of(Group.fallback(group.id(), group.name()).name())
                : lineage.stream().map(Group::name).toList();
    }

    private void resetCutouts() {
        frameBreadcrumbChain = List.of();
        displayedBreadcrumbs = null;
        breadcrumbsInteractive = false;
        breadcrumbsRendered = false;
        breadcrumbEdge.presence = 0.0f;
        breadcrumbTextAlpha = 0.0f;
        fatigueMessageUntil = 0L;
        fatigueEdge.presence = 0.0f;
        fatigueLabel = null;
        viewport.surface().setCutouts(MapViewport.EdgeCutout.NONE, MapViewport.EdgeCutout.NONE);
    }

    private void updateCutouts(long now, float deltaSeconds) {
        MapViewport frame = viewport.surface().viewport();
        if (frame == null || viewport.surface().alpha() <= 0.05f) {
            resetCutouts();
            return;
        }
        viewport.surface().setCutouts(
                updateBreadcrumbCutout(frame, deltaSeconds),
                updateFatigueCutout(frame, now, deltaSeconds));
    }

    private MapViewport.EdgeCutout updateFatigueCutout(MapViewport frame, long now, float deltaSeconds) {
        boolean active = fatigueMessageUntil > now && EffectUtils.hasTravellersFatigue(minecraft.player);
        if (!active) fatigueMessageUntil = 0L;
        fatigueEdge.presence = fadePresence(fatigueEdge.presence, active, deltaSeconds);
        if (fatigueEdge.presence <= 0.001f) {
            fatigueLabel = null;
            return MapViewport.EdgeCutout.NONE;
        }
        fatigueLabel = GuiConstants.elide(font, Component.translatable("message.via_romana.has_fatigue").getString(),
                cutoutTextWidth(frame));
        fatigueTextY = cutoutTextY(frame, true);
        fatigueEdge.centerX = frame.clipX() + frame.clipWidth() * 0.5f;
        fatigueEdge.halfWidth = font.width(fatigueLabel) * 0.5f + CUTOUT_PAD_X;
        fatigueEdge.boundaryY = fatigueTextY - CUTOUT_PAD_INNER;
        return fatigueEdge.cutout(frame);
    }

    private void renderFatigueMessage(GuiGraphics guiGraphics) {
        MapViewport frame = viewport.surface().viewport();
        float alpha = viewport.surface().alpha() * smoothstep(fatigueEdge.presence);
        if (frame == null || fatigueLabel == null || alpha <= 0.05f) return;

        int x = centeredX(frame, font.width(fatigueLabel));
        int color = breadcrumbInk(GuiConstants.TEXT_COLOR_PRIMARY, viewport.surface().renderer().guiTint(), alpha);
        GuiCompat.drawString(guiGraphics, font, fatigueLabel, x, fatigueTextY, color, false);
    }

    @Override
    public void render(MapOverlayContext context) {
        Set<BlockPos> revealedNodes = context.renderer().revealedPositions(context.progress());
        if (sentValidationRequests.size() < destinations.size()) {
            for (BlockPos pos : destinations.keySet()) {
                if (revealedNodes.contains(pos) && sentValidationRequests.add(pos)) {
                    RosettaNetwork.sendToServer(new SignValidationRequestC2S(pos));
                }
            }
        }
        if (cachedSelectableRevealed != revealedNodes.size() || cachedSelectableValidation != validationVersion) {
            groupSelectableCache.clear();
            cachedSelectableRevealed = revealedNodes.size();
            cachedSelectableValidation = validationVersion;
        }
        MapViewport view = context.viewport();
        boolean checkHover = viewport.surface().acceptsInput(context.mouseX(), context.mouseY())
                && view.isMarkerVisibleAt(context.mouseX(), context.mouseY());
        MapDestinationOverlay.PreparedMarkers prepared = MapDestinationOverlay.prepareTeleportMarkers(
                view, viewport.scope().elements(), revealedNodes, invalidatedNodes, sourceNodePos,
                destinationFadeProgress, groupFadeProgress, viewport.unfoldedGroups(),
                group -> groupSelectableCache.computeIfAbsent(group.id(),
                        id -> MapDestinationOverlay.hasSelectableMember(group, sourceNodePos, pos -> isVisibleDestination(pos, revealedNodes))),
                checkHover, context.mouseX(), context.mouseY(), context.deltaSeconds(), DESTINATION_MARKER_SIZE);
        hovered = prepared.hovered();
        MapElement.Group hoveredGroup = hovered instanceof MapElement.Group group ? group : null;
        List<MapElement.Group> openChain = frameBreadcrumbChain;
        UUID openGroup = openChain.isEmpty() ? null : openChain.get(openChain.size() - 1).id();
        if (openGroup != null) haloFades.putIfAbsent(openGroup, 0f);
        if (hoveredGroup != null) haloFades.putIfAbsent(hoveredGroup.id(), 0f);
        if (!haloFades.isEmpty()) {
            List<MapVectorLayer> halos = new ArrayList<>();
            var iterator = haloFades.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                UUID id = entry.getKey();
                boolean active = id.equals(openGroup) || hoveredGroup != null && id.equals(hoveredGroup.id());
                float strength = fadePresence(entry.getValue(), active, context.deltaSeconds());
                var group = groupIndex.get(id);
                if (group == null || !active && strength <= 0) {
                    iterator.remove();
                    continue;
                }
                entry.setValue(strength);
                halos.addAll(haloCache.layers(view, group, smoothstep(strength)));
            }
            if (!halos.isEmpty()) context.drawScreenVectors(halos);
        }
        MapDestinationOverlay.renderPreparedDestinations(context.graphics(), context.renderer(), view, prepared,
                viewport::appendPlayerMarker);
    }

    @Override
    public void renderUnclipped(MapOverlayContext context) {
        renderBreadcrumbs(context.graphics(), context.mouseX(), context.mouseY());
        renderFatigueMessage(context.graphics());
        renderTooltip(context.graphics(), hovered, context.mouseX(), context.mouseY());
    }

    @Override
    public boolean onPrimaryClick(MapViewport frame, double mouseX, double mouseY, int modifiers) {
        FittedBreadcrumbs fitted = displayedBreadcrumbs;
        if (breadcrumbsRendered && fitted != null) {
            int startX = centeredX(frame, fitted.totalWidth());
            for (int i = 0; i < fitted.entries().size() - 1; i++) {
                Crumb crumb = fitted.entries().get(i);
                if (!crumb.contains(startX, fitted.textY(), font.lineHeight + 1, mouseX, mouseY)) continue;
                if (crumb.target() == null) viewport.resetZoom(viewport.scope().bounds());
                else viewport.zoomToGroup(crumb.target());
                return true;
            }
        }
        Set<BlockPos> revealed = viewport.surface().renderer().revealedPositions(getAnimationProgress());
        MapElement hit = findElementAt(revealed, mouseX, mouseY);
        if (hit instanceof MapElement.DirectDestination destination) {
            //? if >=26.1 {
            /*boolean autoWalkRequested = (modifiers & InputConstants.MOD_CONTROL) != 0;
            *///?} else {
            boolean autoWalkRequested = (modifiers & GLFW.GLFW_MOD_CONTROL) != 0;
            //?}
            selectDestination(destinations.get(destination.position()), autoWalkRequested);
            return true;
        }
        if (hit instanceof MapElement.Group group) {
            viewport.zoomToGroup(group);
            return true;
        }
        return false;
    }


    private void renderTooltip(GuiGraphics guiGraphics, MapElement hovered, int mouseX, int mouseY) {
        if (hovered == null) return;
        List<Component> tooltip = new ArrayList<>();
        if (hovered instanceof MapElement.DirectDestination direct) {
            DestinationOption hoveredDestination = destinations.get(direct.position());
            long dist = Math.round(hoveredDestination.distance());
            tooltip.add(Component.translatable("gui.viaromana.distance_" + (dist > 1000 ? "kilometers" : "meters"), hoveredDestination.name(), dist > 1000 ? dist / 1000 : dist));
            List<String> lineage = destinationLineage.get(hoveredDestination.position());
            if (lineage != null && !lineage.isEmpty() && !Objects.equals(lineage, sourceLineage)) {
                tooltip.add(Component.literal(String.join(Group.LINEAGE_SEPARATOR, lineage)).withStyle(ChatFormatting.GRAY));
            }
            tooltip.addAll(destinationTooltips.computeIfAbsent(direct.position(),
                    pos -> buildDestinationTooltip(hoveredDestination.presentationPayloads())));
        } else if (hovered instanceof MapElement.Group hoveredGroup) {
            tooltip.add(Component.literal(hoveredGroup.label()));
            if (hoveredGroup.lineageNames().size() > 1) {
                List<String> parents = hoveredGroup.lineageNames().subList(0, hoveredGroup.lineageNames().size() - 1);
                tooltip.add(Component.literal(String.join(Group.LINEAGE_SEPARATOR, parents)).withStyle(ChatFormatting.GRAY));
            }
            int childGroups = hoveredGroup.children().size();
            Component summary = childGroups > 0
                    ? Component.translatable("gui.viaromana.group_summary_both", childGroups, hoveredGroup.totalDestinations())
                    : Component.translatable("gui.viaromana.group_summary_destinations", hoveredGroup.totalDestinations());
            tooltip.add(summary.copy().withStyle(ChatFormatting.DARK_GRAY));
        }
        if (!tooltip.isEmpty()) GuiCompat.renderComponentTooltip(guiGraphics, font, tooltip, mouseX, mouseY);
    }

    private MapViewport.EdgeCutout updateBreadcrumbCutout(MapViewport frame, float deltaSeconds) {
        List<MapElement.Group> chain = activeBreadcrumbChain(frame.info());
        frameBreadcrumbChain = chain;
        float fadeStep = deltaSeconds / CUTOUT_FADE_SECONDS;
        boolean active = !chain.isEmpty();
        if (active) {
            List<Crumb> entries = new ArrayList<>(chain.size() + 1);
            entries.add(new Crumb(Component.translatable("gui.viaromana.group_breadcrumb_all").getString(), null));
            for (MapElement.Group node : chain) entries.add(new Crumb(node.name(), node));
            int textY = cutoutTextY(frame, false);
            FittedBreadcrumbs target = fitBreadcrumbs(entries, cutoutTextWidth(frame), textY);
            float targetHalfWidth = target.totalWidth() * 0.5f + CUTOUT_PAD_X;
            breadcrumbEdge.centerX = frame.clipX() + frame.clipWidth() * 0.5f;
            breadcrumbEdge.boundaryY = textY + font.lineHeight + CUTOUT_PAD_INNER;
            if (breadcrumbEdge.presence <= 0.001f || displayedBreadcrumbs == null) {
                breadcrumbEdge.halfWidth = targetHalfWidth;
                displayedBreadcrumbs = target;
                breadcrumbTextAlpha = 1.0f;
            } else {
                float blend = Math.min(1.0f, deltaSeconds * 14.0f);
                breadcrumbEdge.halfWidth += (targetHalfWidth - breadcrumbEdge.halfWidth) * blend;
                if (sameBreadcrumbTargets(displayedBreadcrumbs.entries(), target.entries())) {
                    displayedBreadcrumbs = target;
                    breadcrumbTextAlpha = Math.min(1.0f, breadcrumbTextAlpha + fadeStep * 2.0f);
                } else {
                    breadcrumbTextAlpha = Math.max(0.0f, breadcrumbTextAlpha - fadeStep * 2.0f);
                    if (breadcrumbTextAlpha <= 0.001f) displayedBreadcrumbs = target;
                }
            }
            breadcrumbsInteractive = sameBreadcrumbTargets(displayedBreadcrumbs.entries(), target.entries());
        } else {
            breadcrumbsInteractive = false;
        }
        breadcrumbEdge.presence = fadePresence(breadcrumbEdge.presence, active, deltaSeconds);
        if (!active && breadcrumbEdge.presence <= 0.001f) {
            displayedBreadcrumbs = null;
            breadcrumbTextAlpha = 0.0f;
        }
        return breadcrumbEdge.cutout(frame);
    }

    private void renderBreadcrumbs(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        breadcrumbsRendered = false;
        FittedBreadcrumbs fitted = displayedBreadcrumbs;
        MapViewport frame = viewport.surface().viewport();
        float alpha = viewport.surface().alpha() * smoothstep(breadcrumbEdge.presence) * smoothstep(breadcrumbTextAlpha);
        if (fitted == null || frame == null || alpha <= 0.05f) return;

        List<Crumb> entries = fitted.entries();
        int textY = fitted.textY();
        int startX = centeredX(frame, fitted.totalWidth());
        breadcrumbsRendered = breadcrumbsInteractive;

        MapRenderer.LightTint tint = viewport.surface().renderer().guiTint();
        int separatorColor = breadcrumbInk(0x8A7968, tint, alpha);
        for (int i = 0; i < entries.size(); i++) {
            Crumb entry = entries.get(i);
            int cursorX = startX + entry.offset();
            boolean clickable = breadcrumbsInteractive && i < entries.size() - 1;
            int ink = i < entries.size() - 1 ? GuiConstants.TEXT_COLOR_SECONDARY : GuiConstants.TEXT_COLOR_PRIMARY;
            boolean hovered = clickable && entry.contains(startX, textY, font.lineHeight + 1, mouseX, mouseY);
            if (hovered) ink = 0x1F140D;
            int color = breadcrumbInk(ink, tint, alpha);
            if (hovered) {
                int underlineY = textY + font.lineHeight;
                GuiCompat.fill(guiGraphics, cursorX, underlineY, cursorX + entry.width(), underlineY + 1, color);
            }
            GuiCompat.drawString(guiGraphics, font, entry.label(), cursorX, textY, color, false);
            if (i + 1 < entries.size()) {
                String separator = i == 0 ? fitted.firstSeparator() : Group.LINEAGE_SEPARATOR;
                GuiCompat.drawString(guiGraphics, font, separator, cursorX + entry.width(), textY, separatorColor, false);
            }
        }
    }

    private static int centeredX(MapViewport frame, int textWidth) {
        return frame.clipX() + (frame.clipWidth() - textWidth) / 2;
    }

    private static boolean sameBreadcrumbTargets(List<Crumb> a, List<Crumb> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!Objects.equals(a.get(i).targetId(), b.get(i).targetId())) return false;
        }
        return true;
    }

    private static int cutoutTextWidth(MapViewport frame) { return Math.max(40, frame.clipWidth() - 12); }

    private int cutoutTextY(MapViewport frame, boolean bottom) {
        // Match the backdrop before MapRenderer truncates the padded clip.
        float padY = frame.info().padY();
        int topPadding = (int) padY;
        int bottomPadding = (int) Math.ceil(2 * padY) - topPadding;
        return bottom
                ? frame.clipY() + frame.clipHeight() + bottomPadding - CUTOUT_EDGE_OFFSET - font.lineHeight
                : frame.clipY() - topPadding + CUTOUT_EDGE_OFFSET;
    }

    private static float fadePresence(float presence, boolean active, float deltaSeconds) {
        float step = deltaSeconds / CUTOUT_FADE_SECONDS;
        return Math.max(0.0f, Math.min(1.0f, presence + (active ? step : -step)));
    }

    private static final class EdgePresentation {
        private final boolean bottom;
        private float presence;
        private float centerX;
        private float boundaryY;
        private float halfWidth;

        EdgePresentation(boolean bottom) { this.bottom = bottom; }

        MapViewport.EdgeCutout cutout(MapViewport frame) {
            if (presence <= 0.001f || halfWidth <= 0f) return MapViewport.EdgeCutout.NONE;
            float retracted = bottom
                    ? frame.clipY() + frame.clipHeight() + frame.edgeFadePixels()
                    : frame.clipY() - frame.edgeFadePixels();
            float animated = retracted + (boundaryY - retracted) * smoothstep(presence);
            return new MapViewport.EdgeCutout(centerX, animated, halfWidth, CUTOUT_RADIUS);
        }
    }

    private static float smoothstep(float t) {
        float clamped = Math.max(0.0f, Math.min(1.0f, t));
        return clamped * clamped * (3.0f - 2.0f * clamped);
    }

    private FittedBreadcrumbs fitBreadcrumbs(List<Crumb> entries, int maxWidth, int textY) {
        int separatorWidth = font.width(Group.LINEAGE_SEPARATOR);
        int totalWidth = (entries.size() - 1) * separatorWidth;
        for (Crumb entry : entries) totalWidth += font.width(entry.label());
        String firstSeparator = Group.LINEAGE_SEPARATOR;
        if (totalWidth > maxWidth) {
            int minLabelWidth = font.width("M...");
            int maxLabels = Math.max(2, (maxWidth + separatorWidth) / (minLabelWidth + separatorWidth));
            if (entries.size() > maxLabels) {
                entries.subList(1, entries.size() - maxLabels + 1).clear();
                firstSeparator = " ... ";
            }
            int remainingWidth = maxWidth - font.width(firstSeparator) - (entries.size() - 2) * separatorWidth;
            for (int i = 0; i < entries.size(); i++) {
                Crumb entry = entries.get(i);
                String elided = GuiConstants.elide(font, entry.label(), remainingWidth / (entries.size() - i));
                entries.set(i, new Crumb(elided, entry.target()));
                remainingWidth -= font.width(elided);
            }
            totalWidth = maxWidth - remainingWidth;
        }
        int offset = 0;
        for (int i = 0; i < entries.size(); i++) {
            Crumb entry = entries.get(i);
            int width = font.width(entry.label());
            entries.set(i, new Crumb(entry.label(), entry.target(), offset, width));
            offset += width + (i == 0 ? font.width(firstSeparator) : separatorWidth);
        }
        return new FittedBreadcrumbs(entries, firstSeparator, totalWidth, textY);
    }

    private record Crumb(String label, MapElement.Group target, int offset, int width) {
        Crumb(String label, MapElement.Group target) { this(label, target, 0, 0); }
        UUID targetId() { return target == null ? null : target.id(); }
        boolean contains(int startX, int y, int height, double mx, double my) {
            int x = startX + offset;
            return (int) mx >= x && (int) mx < x + width && (int) my >= y && (int) my < y + height;
        }
    }

    private record FittedBreadcrumbs(List<Crumb> entries, String firstSeparator, int totalWidth, int textY) {}

    private static int breadcrumbInk(int color, MapRenderer.LightTint tint, float alpha) {
        return GuiCompat.argb(
                ((color >> 16) & 255) / 255.0f * tint.red(),
                ((color >> 8) & 255) / 255.0f * tint.green(),
                (color & 255) / 255.0f * tint.blue(),
                alpha);
    }

    private List<MapElement.Group> activeBreadcrumbChain(MapCoordinateSystem.MapRenderInfo info) {
        if (viewport.surface().renderer().zoom() <= 1.05f) return List.of();

        List<MapElement.Group> best = new ArrayList<>();
        for (MapElement element : viewport.scope().elements()) {
            if (element instanceof MapElement.Group group) {
                collectUnfoldedChain(group, info, new ArrayList<>(), best);
            }
        }
        return best;
    }

    private void collectUnfoldedChain(
            MapElement.Group group,
            MapCoordinateSystem.MapRenderInfo info,
            List<MapElement.Group> current,
            List<MapElement.Group> best) {
        if (!viewport.unfoldedGroups().contains(group.id())) return;
        BoundingBox b = group.bounds();
        double minX = info.screenX(b.minX());
        double maxX = info.screenX(b.maxX());
        double minY = info.screenY(b.minZ());
        double maxY = info.screenY(b.maxZ());
        double cx = width * 0.5;
        double cy = height * 0.5;
        if (cx < Math.min(minX, maxX) - 24 || cx > Math.max(minX, maxX) + 24
                || cy < Math.min(minY, maxY) - 24 || cy > Math.max(minY, maxY) + 24) return;
        current.add(group);
        if (current.size() > best.size()) {
            best.clear();
            best.addAll(current);
        }
        for (MapElement.Group child : group.children()) {
            collectUnfoldedChain(child, info, current, best);
        }
        current.remove(current.size() - 1);
    }

    private static List<Component> buildDestinationTooltip(List<net.rasanovum.viaromana.api.travel.DestinationApi.DestinationPresentationPayload> serverPayloads) {
        List<Component> lines = new ArrayList<>();
        for (var payload : serverPayloads) {
            var renderer = ClientAddonRegistry.destinationPresentationRenderer(payload.providerId());
            if (renderer != null) lines.addAll(renderer.tooltipLines(payload));
        }
        return lines;
    }

    @Override
    protected boolean onMouseClick(MouseInput input, BooleanSupplier next) {
        return (mapVisible && viewport.surface().click(input.x(), input.y(), input.button(), input.modifiers())) || next.getAsBoolean();
    }

    @Override
    protected boolean onMouseScroll(double mouseX, double mouseY, double scrollX, double scrollY, BooleanSupplier next) {
        return mapVisible && viewport.surface().scroll(mouseX, mouseY, scrollY);
    }

    @Override
    protected boolean onMouseDrag(MouseInput input, double dragX, double dragY, BooleanSupplier next) {
        return mapVisible && ((input.button() == 0 && viewport.surface().pan(input.x(), input.y(), dragX, dragY)) || next.getAsBoolean());
    }

    private void selectDestination(DestinationOption destination, boolean autoWalkRequested) {
        if (minecraft == null || minecraft.player == null) return;
        if (!TravelService.canRequestTravel(minecraft.player, autoWalkRequested)) return;
        if (EffectUtils.hasTravellersFatigue(minecraft.player)) {
            fatigueMessageUntil = Util.getMillis() + FATIGUE_MESSAGE_DURATION_MILLIS;
            return;
        }
        if (ClientGraphContext.getInstance().getCharting().isActive() || FadeManager.isActive()) {
            HudMessageManager.queueMessage(ClientGraphContext.getInstance().getCharting().isActive()
                    ? "message.via_romana.cannot_warp_when_recording"
                    : "message.via_romana.cannot_warp_when_warping");
            this.onClose();
            return;
        }
        RosettaNetwork.sendToServer(new TeleportRequestC2S(this.signPos, destination.position(), autoWalkRequested));
        this.onClose();
    }

    public void handleSignValidation(BlockPos nodePos, boolean isValid) {
        if (isValid ? invalidatedNodes.remove(nodePos) : invalidatedNodes.add(nodePos)) {
            validationVersion++;
        }
    }

    private float getAnimationProgress() {
        if (animationStartMillis < 0L) animationStartMillis = Util.getMillis();
        float duration = ViaRomanaConfig.spline_animation_time * 1000.0f;
        return duration <= 0f ? 1.0f : Math.min(1.0f, (Util.getMillis() - animationStartMillis) / duration);
    }

    private MapElement findElementAt(Set<BlockPos> revealed, double mouseX, double mouseY) {
        MapViewport view = viewport.surface().viewport();
        if (view == null) return null;
        float surfaceAlpha = view.opacity();
        return viewport.findElementAt(mouseX, mouseY,
                position -> isVisibleDestination(position, revealed)
                        && destinationFadeProgress.getOrDefault(position, 0f) * surfaceAlpha > 0.05f,
                position -> isVisibleDestination(position, revealed),
                group -> groupFadeProgress.getOrDefault(group.id(), 0f) * surfaceAlpha > 0.05f);
    }

    private boolean isVisibleDestination(BlockPos position, Set<BlockPos> revealed) {
        return revealed.contains(position) && !invalidatedNodes.contains(position);
    }

    @Override
    public void removed() {
        viewport.close();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
