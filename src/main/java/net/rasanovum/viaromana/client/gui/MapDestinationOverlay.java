package net.rasanovum.viaromana.client.gui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.cartography.client.gui.MapCoordinateSystem;
import net.rasanovum.cartography.client.gui.MapRenderer;
import net.rasanovum.cartography.client.gui.MapViewport;
import net.rasanovum.cartography.client.map.MapVectorLayer;
import net.rasanovum.cartography.client.map.MapVectorPath;
import net.rasanovum.cartography.client.map.MapVectorStyle;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.client.GroupEmblemClientApi;
import net.rasanovum.viaromana.api.client.GroupEmblemClientApi.Dimensions;
import net.rasanovum.viaromana.api.client.GroupEmblemClientApi.ResolvedTexture;
import net.rasanovum.viaromana.api.group.GroupTerritory;
import net.rasanovum.viaromana.client.map.MapScope.DestinationMarker;
import net.rasanovum.viaromana.client.map.MapScope.GroupMarker;
import net.rasanovum.viaromana.client.map.MapScope.MapElement;
import net.rasanovum.viaromana.path.DestinationIcon;
import org.jetbrains.annotations.Nullable;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class MapDestinationOverlay {
    public static final ResourceLocation GROUP_MARKER_TEXTURE = RegistryCompat.getLocation("via_romana:textures/screens/marker_town.png");
    public static final ResourceLocation FOV_INDICATOR_TEXTURE = RegistryCompat
            .getLocation("via_romana:textures/screens/fov_indicator.png");

    private static final float GROUP_UNFOLD_THRESHOLD = 0.32f;
    private static final float GROUP_REFOLD_THRESHOLD = 0.26f;
    private static final float GROUP_CLICK_UNFOLD_RATIO = 0.38f;
    private static final float MAX_ZOOM_UNFOLD_RATIO = 0.92f;
    private static final int GROUP_HALO_PADDING = 14;

    private MapDestinationOverlay() {}

    public record PreparedMarkers(List<VisibleMarker> markers, @Nullable MapElement hovered) {}

    public record VisibleMarker(MapElement element, MarkerGeometry geometry, float opacity) {}

    public static PreparedMarkers prepareTeleportMarkers(MapViewport viewport, List<MapElement> elements, Predicate<BlockPos> revealed, BlockPos sourceNode, Map<BlockPos, Float> destinationFadeProgress, Map<UUID, Float> groupFadeProgress, @Nullable Set<UUID> unfoldedGroups, boolean checkHover, double mouseX, double mouseY, float delta, int destinationMarkerSize) {
        if (viewport == null) return new PreparedMarkers(List.of(), null);
        List<VisibleMarker> markers = new ArrayList<>();
        MarkerHit hover = new MarkerHit(mouseX, mouseY);
        float viewportOpacity = viewport.opacity();
        visitVisible(elements, viewport, unfoldedGroups, group -> groupFadeProgress.remove(group.id()), element -> {
            float fade;
            if (element instanceof GroupMarker group) {
                Float previous = groupFadeProgress.get(group.id());
                if (previous == null) clearDescendantFades(group, destinationFadeProgress, groupFadeProgress);
                fade = selectable(group, sourceNode, revealed) ? advanceFade(previous == null ? 0f : previous, delta) : 0f;
                if (previous == null || previous != fade) groupFadeProgress.put(group.id(), fade);
            } else {
                BlockPos pos = element.position();
                if (pos.equals(sourceNode)) return false;
                fade = destinationFadeProgress.getOrDefault(pos, 0f);
                if (fade < 1f && revealed.test(pos)) {
                    fade = advanceFade(fade, delta);
                    destinationFadeProgress.put(pos, fade);
                }
            }
            float opacity = fade * viewportOpacity;
            if (!MapViewport.isMarkerVisible(opacity)) return false;
            MarkerGeometry geom = geometry(element, viewport, destinationMarkerSize, true);
            if (!withinViewport(viewport, geom)) return false;
            markers.add(new VisibleMarker(element, geom, opacity));
            if (checkHover && hover.accepts(element)) hover.test(element, geom);
            return false;
        });
        return new PreparedMarkers(markers, hover.element);
    }

    public static void renderPreparedDestinations(GuiGraphics guiGraphics, MapRenderer renderer, MapViewport viewport, PreparedMarkers prepared, @Nullable Consumer<Map<ResourceLocation, List<MarkerDrawCall>>> appendOverlays) {
        if (viewport == null) return;
        Map<ResourceLocation, List<MarkerDrawCall>> batches = new LinkedHashMap<>();
        for (VisibleMarker marker : prepared.markers()) {
            addMarkerToBatch(batches, renderer, marker.element(), marker.geometry(), marker.opacity(),
                    marker.element() == prepared.hovered());
        }
        if (appendOverlays != null) appendOverlays.accept(batches);
        flush(guiGraphics, viewport, batches);
    }

    public static void renderStaticDestinations(GuiGraphics guiGraphics, MapRenderer renderer, MapViewport viewport, List<MapElement> elements, BlockPos sourceNode, Predicate<BlockPos> revealed, @Nullable Set<UUID> unfoldedGroups, int destinationMarkerSize) {
        if (viewport == null) return;
        float opacity = viewport.opacity();
        if (!MapViewport.isMarkerVisible(opacity)) return;
        Map<ResourceLocation, List<MarkerDrawCall>> batches = new LinkedHashMap<>();
        visitVisible(elements, viewport, unfoldedGroups, group -> {}, element -> {
            if (!selectable(element, sourceNode, revealed)) return false;
            MarkerGeometry geom = geometry(element, viewport, destinationMarkerSize, false);
            if (withinViewport(viewport, geom)) {
                addMarkerToBatch(batches, renderer, element, geom, opacity, false);
            }
            return false;
        });
        flush(guiGraphics, viewport, batches);
    }

    private static boolean withinViewport(MapViewport viewport, MarkerGeometry geom) {
        MarkerDimensions dims = geom.dimensions();
        float halfW = dims.width() * 0.5f;
        float halfH = dims.height() * 0.5f;
        return geom.x() + halfW + 1 >= viewport.clipX()
                && geom.x() - halfW <= viewport.clipX() + viewport.clipWidth()
                && geom.y() + halfH + 1 >= viewport.clipY()
                && geom.y() - halfH <= viewport.clipY() + viewport.clipHeight();
    }

    public static final class HaloCache {
        private final Map<UUID, Entry> entries = new HashMap<>();

        public void clear() { entries.clear(); }

        public List<MapVectorLayer> layers(MapViewport viewport, GroupMarker group, float strength) {
            if (viewport == null || group == null || !MapViewport.isMarkerVisible(viewport.opacity()) || strength <= 0) return List.of();
            Entry entry = entries.get(group.id());
            if (entry == null || entry.group != group) {
                entry = buildEntry(group);
                entries.put(group.id(), entry);
            }
            List<MapVectorPath> paths = entry.paths(viewport.info());
            if (paths.isEmpty()) return List.of();
            MapVectorStyle style = new MapVectorStyle(
                    new MapVectorStyle.Stroke(withAlpha(entry.color, entry.strokeAlpha * strength),
                            MapVectorStyle.Width.fixed(1.5), MapVectorStyle.Pattern.dashed(10, 0.6)),
                    withAlpha(entry.color, 0.16f * strength));
            return paths.stream().map(path -> new MapVectorLayer(path, style)).toList();
        }

        private static Entry buildEntry(GroupMarker group) {
            GroupTerritory territory = group.metadata().territory();
            if (territory != null && !territory.polygons().isEmpty()) return new Entry(group, null, 0.65f);
            List<MapVectorPath.Point> positions = new ArrayList<>();
            group.visitOutline(pos -> positions.add(worldPoint(pos)));
            if (positions.isEmpty()) positions.add(worldPoint(group.position()));
            return new Entry(group, RoundedHull.convexHull(positions), 0.55f);
        }

        private static final class Entry {
            final GroupMarker group;
            final @Nullable List<MapVectorPath.Point> worldHull;
            final int color;
            final float strokeAlpha;
            double originX = Double.NaN;
            double originY = Double.NaN;
            double worldScale = Double.NaN;
            List<List<MapVectorPath.Point>> scaledPoints = List.of();
            List<MapVectorPath> screenPaths = List.of();

            Entry(GroupMarker group, @Nullable List<MapVectorPath.Point> worldHull, float strokeAlpha) {
                this.group = group;
                this.color = group.metadata().resolveColor();
                this.worldHull = worldHull;
                this.strokeAlpha = strokeAlpha;
            }

            List<MapVectorPath> paths(MapCoordinateSystem.MapRenderInfo info) {
                if (originX == info.worldOriginX() && originY == info.worldOriginY() && worldScale == info.worldScale()) return screenPaths;
                if (worldScale != info.worldScale()) {
                    worldScale = info.worldScale();
                    if (worldHull == null) {
                        scaledPoints = group.metadata().territory().polygons().stream()
                                .filter(p -> p.vertices().size() >= 3)
                                .map(p -> p.vertices().stream()
                                        .map(v -> new MapVectorPath.Point((v.x() + 0.5) * worldScale, (v.z() + 0.5) * worldScale))
                                        .toList())
                                .toList();
                    } else {
                        List<MapVectorPath.Point> outline = RoundedHull.expand(
                                worldHull.stream().map(p -> new MapVectorPath.Point(
                                        (p.x() + 0.5) * worldScale, (p.y() + 0.5) * worldScale)).toList(),
                                GROUP_HALO_PADDING);
                        scaledPoints = outline.isEmpty() ? List.of() : List.of(outline);
                    }
                }
                originX = info.worldOriginX();
                originY = info.worldOriginY();
                if (scaledPoints.isEmpty()) {
                    screenPaths = List.of();
                    return screenPaths;
                }
                List<MapVectorPath> translated = new ArrayList<>(scaledPoints.size());
                for (List<MapVectorPath.Point> ring : scaledPoints) {
                    List<MapVectorPath.Point> moved = new ArrayList<>(ring.size());
                    for (MapVectorPath.Point p : ring) {
                        moved.add(new MapVectorPath.Point(originX + p.x(), originY + p.y()));
                    }
                    translated.add(MapVectorPath.polygon(moved));
                }
                screenPaths = translated;
                return screenPaths;
            }
        }
    }

    private static MapVectorPath.Point worldPoint(BlockPos pos) {
        return new MapVectorPath.Point(pos.getX(), pos.getZ());
    }

    static MarkerDimensions resolveGroupDimensions(GroupMarker group, int markerSize, boolean animated) {
        int target = (animated ? (int) (markerSize * 1.5f) : markerSize + 4)
                + (group.children().isEmpty() ? 0 : 3);
        ResolvedTexture resolved = GroupEmblemClientApi.resolve(group.metadata().emblem());
        Dimensions dims = resolved.fitWithin(target, 4);
        return new MarkerDimensions(resolved.texture(), dims.width(), dims.height());
    }

    public static void appendPlayerMarker(Map<ResourceLocation, List<MarkerDrawCall>> batches, MapRenderer renderer, MapViewport viewport, double worldX, double worldZ, ResourceLocation skin, float yawDegrees, int headSize, int fovIndicatorSize) {
        if (viewport == null || skin == null) return;
        float opacity = viewport.opacity();
        if (!MapViewport.isMarkerVisible(opacity)) return;
        float screenX = (float) viewport.info().screenX(worldX);
        float screenY = (float) viewport.info().screenY(worldZ);
        MapRenderer.LightTint tint = renderer.guiTint();
        float red = 0.8f * tint.red();
        float green = 0.8f * tint.green();
        float blue = 0.8f * tint.blue();
        batches.computeIfAbsent(FOV_INDICATOR_TEXTURE, k -> new ArrayList<>(1))
                .add(new MarkerDrawCall(-fovIndicatorSize / 2.0f, 0, fovIndicatorSize, fovIndicatorSize,
                        0, 0, 1, 1, red, green, blue, opacity, screenX, screenY, yawDegrees, true));
        List<MarkerDrawCall> head = batches.computeIfAbsent(skin, k -> new ArrayList<>(3));
        float x = screenX - headSize / 2.0f;
        float y = screenY - headSize / 2.0f;
        head.add(new MarkerDrawCall(x + 1, y + 1, headSize, headSize, 8 / 64f, 8 / 64f, 16 / 64f, 16 / 64f, 0, 0, 0, 0.5f * opacity));
        head.add(new MarkerDrawCall(x, y, headSize, headSize, 8 / 64f, 8 / 64f, 16 / 64f, 16 / 64f, red, green, blue, opacity));
        head.add(new MarkerDrawCall(x, y, headSize, headSize, 40 / 64f, 8 / 64f, 48 / 64f, 16 / 64f, red, green, blue, opacity));
    }

    public static boolean isGroupUnfolded(GroupMarker group, MapCoordinateSystem.MapRenderInfo info, int viewportWidth, int viewportHeight, @Nullable Set<UUID> previouslyUnfolded) {
        float maxScale = Math.max(info.baseScale(), MapCoordinateSystem.MAX_TOTAL_SCALE);
        boolean unfolded = (group.members().isEmpty() && group.children().size() == 1)
                || group.totalDestinations() < 2
                || info.scale() >= maxScale * MAX_ZOOM_UNFOLD_RATIO;

        if (!unfolded) {
            float groupSizePx = maxSpan(group.bounds()) * (float) info.worldScale();
            float viewportSizePx = viewportSpan(viewportWidth, viewportHeight);
            float threshold = (previouslyUnfolded != null && previouslyUnfolded.contains(group.id()))
                    ? GROUP_REFOLD_THRESHOLD
                    : GROUP_UNFOLD_THRESHOLD;
            unfolded = (groupSizePx / viewportSizePx) > threshold;
        }

        if (previouslyUnfolded != null) {
            if (unfolded) previouslyUnfolded.add(group.id());
            else if (previouslyUnfolded.remove(group.id())) {
                for (GroupMarker child : group.children()) child.visitGroups(current -> previouslyUnfolded.remove(current.id()));
            }
        }
        return unfolded;
    }

    static float minScaleToUnfold(GroupMarker group, MapCoordinateSystem.MapRenderInfo info, int viewportWidth, int viewportHeight) {
        float maxScale = Math.max(info.baseScale(), MapCoordinateSystem.MAX_TOTAL_SCALE);
        float maxSpan = maxSpan(group.bounds());
        if (maxSpan <= 0.0f) return maxScale;
        float viewportSizePx = viewportSpan(viewportWidth, viewportHeight);
        float required = (GROUP_CLICK_UNFOLD_RATIO * viewportSizePx * (float) (info.scale() / info.worldScale())) / maxSpan;
        return Math.min(maxScale, required);
    }

    private static int maxSpan(BoundingBox bounds) {
        return Math.max(bounds.maxX() - bounds.minX(), bounds.maxZ() - bounds.minZ());
    }

    private static float viewportSpan(int width, int height) { return Math.max(1f, Math.min(width, height)); }

    public static boolean isMarkerHit(float screenX, float screenY, double mouseX, double mouseY, int markerWidth, int markerHeight) {
        return Math.abs(mouseX - screenX) <= Math.max(4, markerWidth / 2.0f)
                && Math.abs(mouseY - screenY) <= Math.max(4, markerHeight / 2.0f);
    }

    public static ResourceLocation iconFor(DestinationIcon icon) {
        return icon != null ? icon.texture() : GROUP_MARKER_TEXTURE;
    }

    static final class MarkerHit {
        private final double mouseX;
        private final double mouseY;
        MapElement element;

        MarkerHit(double mouseX, double mouseY) {
            this.mouseX = mouseX;
            this.mouseY = mouseY;
        }

        // The first destination wins, even if a group was encountered first.
        boolean accepts(MapElement candidate) {
            return element == null || element instanceof GroupMarker && candidate instanceof DestinationMarker;
        }

        boolean test(MapElement candidate, MarkerGeometry geometry) {
            if (!geometry.hits(mouseX, mouseY)) return false;
            element = candidate;
            return candidate instanceof DestinationMarker;
        }
    }

    static boolean visitVisible(List<? extends MapElement> elements, MapViewport viewport, @Nullable Set<UUID> unfolded, Consumer<GroupMarker> onUnfolded, Predicate<MapElement> marker) {
        for (MapElement element : elements) {
            if (element instanceof GroupMarker group
                    && isGroupUnfolded(group, viewport.info(), viewport.clipWidth(), viewport.clipHeight(), unfolded)) {
                onUnfolded.accept(group);
                if (visitVisible(group.children(), viewport, unfolded, onUnfolded, marker)) return true;
                for (MapElement member : group.members()) {
                    if (marker.test(member)) return true;
                }
            } else if (marker.test(element)) {
                return true;
            }
        }
        return false;
    }

    static boolean selectable(MapElement element, BlockPos source, Predicate<BlockPos> revealed) {
        return element instanceof GroupMarker group
                ? group.anyMember(member -> !member.position().equals(source) && revealed.test(member.position()))
                : !element.position().equals(source) && revealed.test(element.position());
    }

    static MarkerGeometry geometry(MapElement element, MapViewport viewport, int size, boolean animated) {
        MarkerDimensions dims = element instanceof GroupMarker group
                ? resolveGroupDimensions(group, size, animated)
                : new MarkerDimensions(iconFor(((DestinationMarker) element).icon()), size, size);
        float x = viewport.info().screenX(element.position());
        float y = viewport.info().screenY(element.position());
        return new MarkerGeometry(x, y, dims);
    }

    private static float advanceFade(float previous, float delta) {
        return Math.min(1.0f, previous + delta / 0.2f);
    }

    static void flush(GuiGraphics graphics, MapViewport viewport, Map<ResourceLocation, List<MarkerDrawCall>> batches) {
        MapMarkerCompat.flushMarkerBatches(graphics, batches, viewport.clipX(), viewport.clipY(),
                viewport.clipWidth(), viewport.clipHeight());
    }

    private static void clearDescendantFades(GroupMarker group, Map<BlockPos, Float> destinationFadeProgress, Map<UUID, Float> groupFadeProgress) {
        group.visitGroups(current -> {
            if (current != group) groupFadeProgress.remove(current.id());
            current.members().forEach(member -> destinationFadeProgress.remove(member.position()));
        });
    }

    private static void addMarkerToBatch(Map<ResourceLocation, List<MarkerDrawCall>> batches, MapRenderer renderer, MapElement element, MarkerGeometry geometry, float opacity, boolean isHovered) {
        MarkerDimensions dimensions = geometry.dimensions();
        int markerWidth = dimensions.width();
        int markerHeight = dimensions.height();
        List<MarkerDrawCall> list = batches.computeIfAbsent(dimensions.texture(), k -> new ArrayList<>());
        float x = geometry.x() - markerWidth / 2.0f;
        float y = geometry.y() - markerHeight / 2.0f;
        list.add(new MarkerDrawCall(x + 1, y + 1, markerWidth, markerHeight, 0, 0, 1, 1, 0, 0, 0, opacity * 0.4f));

        float brightness = isHovered ? 1.0f : 0.8f;
        MapRenderer.LightTint tint = element instanceof GroupMarker group
                ? renderer.overlayTint(averageBlockLight(renderer, group))
                : renderer.overlayTint(element.position());
        list.add(new MarkerDrawCall(
                x, y, markerWidth, markerHeight, 0, 0, 1, 1,
                brightness * tint.red(), brightness * tint.green(), brightness * tint.blue(), opacity));
    }

    private static int averageBlockLight(MapRenderer renderer, GroupMarker rootGroup) {
        return renderer.cachedLight(rootGroup, () -> {
            int[] totals = new int[2];
            rootGroup.visitGroups(group -> {
                for (DestinationMarker member : group.members()) {
                    totals[0] += renderer.blockLight(member.position());
                    totals[1]++;
                }
            });
            return totals[1] == 0 ? 0 : Math.round((float) totals[0] / totals[1]);
        });
    }

    private static int withAlpha(int rgb, float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255.0f)));
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    record MarkerGeometry(float x, float y, MarkerDimensions dimensions) {
        boolean hits(double mouseX, double mouseY) {
            return isMarkerHit(x, y, mouseX, mouseY, dimensions.width(), dimensions.height());
        }
    }

    record MarkerDimensions(ResourceLocation texture, int width, int height) {}

    public static void clearBuffers() {
        MapMarkerCompat.clearBuffers();
    }

    interface MarkerVertex {
        void emit(float x, float y, float u, float v);
    }

    public record MarkerDrawCall(
            float x, float y, float width, float height,
            float u0, float v0, float u1, float v1,
            float r, float g, float b, float a,
            float pivotX, float pivotY, float yawDeg, boolean pivoted) {
        void emitPivoted(MarkerVertex vertex) {
            double rad = Math.toRadians(yawDeg);
            float cos = (float) Math.cos(rad);
            float sin = (float) Math.sin(rad);
            float right = x + width;
            float bottom = y + height;
            vertex.emit(pivotX + x * cos - bottom * sin, pivotY + x * sin + bottom * cos, u0, v1);
            vertex.emit(pivotX + right * cos - bottom * sin, pivotY + right * sin + bottom * cos, u1, v1);
            vertex.emit(pivotX + right * cos - y * sin, pivotY + right * sin + y * cos, u1, v0);
            vertex.emit(pivotX + x * cos - y * sin, pivotY + x * sin + y * cos, u0, v0);
        }

        MarkerDrawCall(float x, float y, float width, float height, float u0, float v0, float u1, float v1, float r, float g, float b, float a) {
            this(x, y, width, height, u0, v0, u1, v1, r, g, b, a, 0f, 0f, 0f, false);
        }
    }
}
