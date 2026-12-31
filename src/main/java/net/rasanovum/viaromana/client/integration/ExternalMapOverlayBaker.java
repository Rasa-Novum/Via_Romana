package net.rasanovum.viaromana.client.integration;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.rasanovum.cartography.map.storage.ClientMapManager;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.client.integration.ExternalMapOverlayData.NetworkOverlay;
import net.rasanovum.viaromana.client.integration.ExternalMapPathTiles.PathTile;
import net.rasanovum.viaromana.map.PathRasterizer;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class ExternalMapOverlayBaker {
    // Budget 1 MiB per RGBA tile for each displayed set and its pending bake.
    public static final int MAX_TILES = 64;
    private record Scope(NetworkOverlay desired, PreparedPaths applied) {}
    private final Map<UUID, Scope> scopes = new HashMap<>();
    private PathTile focus = new PathTile(0, 0);
    private volatile long generation;
    private List<Update> completed;
    private boolean baking;
    private final Consumer<List<Update>> apply;

    public ExternalMapOverlayBaker(Consumer<List<Update>> apply) {
        this.apply = apply;
    }

    public void refresh(ExternalMapOverlayData data) {
        if (data.networks().isEmpty() && data.deletedScopeIds().isEmpty()) return;
        generation++;
        data.deletedScopeIds().forEach(scopes::remove);
        data.networks().forEach(network -> scopes.compute(network.id(),
                (id, old) -> new Scope(network, old == null ? null : old.applied())));
        startPending();
    }

    public void focus(PathTile tile) {
        if (tile.equals(focus)) return;
        focus = tile;
        generation++;
        startPending();
    }

    public void clear() {
        generation++;
        scopes.clear();
        closeImages(takeCompleted());
    }

    private void startPending() {
        if (baking || scopes.isEmpty()) return;
        long revision = generation;
        var snapshot = List.copyOf(scopes.values());
        PathTile origin = focus;
        baking = true;
        ClientMapManager.getInstance().prepareOverlay(() -> bake(snapshot, origin)).whenComplete((updates, failure) -> {
            handOff(revision, updates);
            Minecraft.getInstance().execute(() -> finish(revision, failure));
        });
    }

    private synchronized void handOff(long revision, List<Update> updates) {
        if (revision == generation) {
            completed = updates;
        } else {
            closeImages(updates);
        }
    }

    private synchronized List<Update> takeCompleted() {
        List<Update> updates = completed;
        completed = null;
        return updates;
    }

    private void finish(long revision, Throwable failure) {
        List<Update> updates = takeCompleted();
        try {
            if (revision != generation) return;
            if (failure != null) {
                ViaRomana.LOGGER.warn("Failed to prepare external map overlays", failure);
            } else if (updates != null) {
                apply.accept(updates);
                if (revision != generation) return;
                boolean retry = false;
                for (Update result : updates) {
                    UUID id = result.network().id();
                    var paths = new PreparedPaths(result.network(), result.segments(), result.selected(), Set.copyOf(result.failedTiles()));
                    PreparedPaths old = scopes.put(id, new Scope(result.network(), paths)).applied();
                    if (!result.failedTiles().isEmpty() && (old == null || !old.failedTiles().containsAll(result.failedTiles()))) {
                        retry = true;
                    }
                }
                // Retry once per refresh to avoid looping on a persistent failure.
                if (retry) generation++;
            }
        } catch (RuntimeException exception) {
            ViaRomana.LOGGER.warn("Failed to apply external map overlays", exception);
        } finally {
            closeImages(updates);
            baking = false;
            if (revision != generation) startPending();
        }
    }

    private static void closeImages(List<Update> updates) {
        if (updates != null) updates.forEach(Update::closeImages);
    }

    private record Candidate(UUID scope, PathTile tile) {}

    private static List<Update> bake(List<Scope> scopes, PathTile origin) {
        // A tile boundary crossing can displace unchanged scopes from the budget.
        var nearest = new TreeSet<>(Comparator.comparingLong((Candidate c) -> c.tile().distanceSquared(origin))
                .thenComparing(Candidate::scope).thenComparingInt(c -> c.tile().x()).thenComparingInt(c -> c.tile().z()));
        Map<UUID, List<PathRasterizer.Segment>> paths = new HashMap<>();
        for (Scope scope : scopes) {
            NetworkOverlay network = scope.desired();
            PreparedPaths old = scope.applied();
            var segments = old != null && old.network().nodes().equals(network.nodes())
                    ? old.segments()
                    : PathRasterizer.buildStableSegments(network.nodes());
            paths.put(network.id(), segments);
            for (var segment : segments) {
                ExternalMapPathTiles.forEachOccupiedTile(segment, tile -> {
                    nearest.add(new Candidate(network.id(), tile));
                    if (nearest.size() > MAX_TILES) nearest.pollLast();
                });
            }
        }
        Map<UUID, Set<PathTile>> selected = new HashMap<>();
        for (Candidate c : nearest) selected.computeIfAbsent(c.scope(), ignored -> new HashSet<>()).add(c.tile());

        List<Update> baked = new ArrayList<>();
        try {
            for (Scope scope : scopes) {
                NetworkOverlay network = scope.desired();
                PreparedPaths old = scope.applied();
                var segments = paths.get(network.id());
                Set<PathTile> wanted = selected.getOrDefault(network.id(), Set.of());
                if (old != null && old.network() == network && old.selected().equals(wanted) && old.failedTiles().isEmpty()) {
                    continue;
                }
                Set<PathTile> redraw = new HashSet<>(wanted);
                if (old != null) {
                    redraw.removeAll(old.selected());
                    redraw.addAll(old.failedTiles());
                    if (segments != old.segments() && !wanted.isEmpty()) {
                        redraw.addAll(ExternalMapPathTiles.changedTiles(old.segments(), segments));
                    }
                    redraw.retainAll(wanted);
                }
                Set<PathTile> changed = old == null ? new HashSet<>() : new HashSet<>(old.selected());
                changed.removeAll(wanted);
                changed.addAll(redraw);
                var images = redraw.isEmpty()
                        ? List.<ExternalMapPathTiles.BakedPathTile>of()
                        : ExternalMapPathTiles.bakeTiles(segments, redraw);
                baked.add(new Update(network, segments, wanted, changed, images, new HashSet<>()));
            }
            return baked;
        } catch (RuntimeException | Error failure) {
            baked.forEach(Update::closeImages);
            throw failure;
        }
    }

    private record PreparedPaths(NetworkOverlay network, List<PathRasterizer.Segment> segments,
            Set<PathTile> selected, Set<PathTile> failedTiles) {}

    public record Update(NetworkOverlay network, List<PathRasterizer.Segment> segments,
            Set<PathTile> selected, Set<PathTile> changedTiles,
            List<ExternalMapPathTiles.BakedPathTile> pathTiles, Set<PathTile> failedTiles) {
        private void closeImages() {
            pathTiles.forEach(ExternalMapPathTiles.BakedPathTile::closeUnclaimed);
        }
    }
}
