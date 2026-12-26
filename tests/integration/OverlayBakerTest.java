import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.rasanovum.viaromana.client.map.MapNodeInfo;
import net.rasanovum.viaromana.client.integration.ExternalMapOverlayBaker;
import net.rasanovum.viaromana.client.integration.ExternalMapOverlayData;
import net.rasanovum.viaromana.client.integration.ExternalMapPathTiles;

public final class OverlayBakerTest {
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-000000000002");


    public static void main(String[] args) throws Exception {
        supersedingDeltas();
        clearDuringBake();
        clearBeforeClientCallback();
        partialFailureClosesImages();
        metadataOnlySkipsPathBake();
        boundedAcrossScopesAndTravel();
        boundedWithinOneScope();
        System.out.println("OverlayBakerTest passed");
    }

    private static void supersedingDeltas() throws Exception {
        List<List<ExternalMapOverlayBaker.Update>> applied = new ArrayList<>();
        ExternalMapOverlayBaker baker = claimingBaker(applied);
        ExternalMapPathTiles.blockNext();
        baker.refresh(delta(network(A, "path-a", "marker-a")));
        ExternalMapPathTiles.awaitBlocked();
        baker.refresh(delta(network(B, "path-b", "marker-b")));
        ExternalMapPathTiles.release();
        Minecraft.getInstance().awaitCallback();
        Minecraft.getInstance().drain();
        Minecraft.getInstance().awaitCallback();
        Minecraft.getInstance().drain();

        check(applied.size() == 1, "Only current revision applies");
        Set<UUID> ids = applied.get(0).stream().map(update -> update.network().id()).collect(java.util.stream.Collectors.toSet());
        check(ids.equals(Set.of(A, B)), "B update retains the unapplied A scope");
        check(ExternalMapPathTiles.closedImages == 1, "Stale A image closes");
    }

    private static void clearDuringBake() throws Exception {
        List<List<ExternalMapOverlayBaker.Update>> applied = new ArrayList<>();
        ExternalMapOverlayBaker baker = new ExternalMapOverlayBaker(applied::add);
        int closedBefore = ExternalMapPathTiles.closedImages;
        ExternalMapPathTiles.blockNext();
        baker.refresh(delta(network(A, "clear-me", "marker")));
        ExternalMapPathTiles.awaitBlocked();
        baker.clear();
        ExternalMapPathTiles.release();
        Minecraft.getInstance().awaitCallback();
        Minecraft.getInstance().drain();
        check(applied.isEmpty(), "Clear invalidates active bake");
        check(ExternalMapPathTiles.closedImages == closedBefore + 1, "Clear disposes stale image");
    }

    private static void clearBeforeClientCallback() throws Exception {
        List<List<ExternalMapOverlayBaker.Update>> applied = new ArrayList<>();
        ExternalMapOverlayBaker baker = new ExternalMapOverlayBaker(applied::add);
        int closedBefore = ExternalMapPathTiles.closedImages;
        baker.refresh(delta(network(A, "completed", "marker")));
        Minecraft.getInstance().awaitCallback();
        baker.clear();
        check(ExternalMapPathTiles.closedImages == closedBefore + 1, "Clear releases completed images immediately");
        Minecraft.getInstance().drain();
        check(applied.isEmpty(), "Queued callback cannot apply a cleared image");
        check(ExternalMapPathTiles.closedImages == closedBefore + 1, "Queued callback cannot close it twice");
    }

    private static void partialFailureClosesImages() throws Exception {
        List<List<ExternalMapOverlayBaker.Update>> applied = new ArrayList<>();
        ExternalMapOverlayBaker baker = new ExternalMapOverlayBaker(applied::add);
        int closedBefore = ExternalMapPathTiles.closedImages;
        ExternalMapPathTiles.failOnSecondNextBake();
        baker.refresh(new ExternalMapOverlayData(List.of(
                network(A, "first", "marker"), network(B, "second", "marker")), List.of(), false));
        Minecraft.getInstance().awaitCallback();
        Minecraft.getInstance().drain();
        check(applied.isEmpty(), "Failed partial bake does not apply");
        check(ExternalMapPathTiles.closedImages == closedBefore + 1, "Partial bake closes prior image");
    }

    private static void metadataOnlySkipsPathBake() throws Exception {
        List<List<ExternalMapOverlayBaker.Update>> applied = new ArrayList<>();
        ExternalMapOverlayBaker baker = claimingBaker(applied);
        baker.refresh(delta(network(A, "same-path", "old-marker")));
        Minecraft.getInstance().awaitCallback();
        Minecraft.getInstance().drain();
        int bakesBefore = ExternalMapPathTiles.bakeCalls;
        baker.refresh(delta(network(A, "same-path", "new-marker")));
        Minecraft.getInstance().awaitCallback();
        Minecraft.getInstance().drain();
        check(applied.size() == 2, "Marker update reaches apply");
        check(applied.get(1).get(0).changedTiles().isEmpty(), "Unchanged paths have no dirty tiles");
        check(ExternalMapPathTiles.bakeCalls == bakesBefore, "Marker update skips path baking");
    }

    private static void boundedWithinOneScope() throws Exception {
        List<List<ExternalMapOverlayBaker.Update>> applied = new ArrayList<>();
        var baker = new ExternalMapOverlayBaker(applied::add);
        int closedBefore = ExternalMapPathTiles.closedImages;
        baker.refresh(delta(network(A, "huge", "marker")));
        Minecraft.getInstance().awaitCallback();
        Minecraft.getInstance().drain();
        int limit = ExternalMapOverlayBaker.MAX_TILES;
        check(applied.get(0).get(0).pathTiles().size() == limit, "One scope bypassed the budget");
        check(ExternalMapPathTiles.closedImages == closedBefore + limit, "Unclaimed images leaked");
        baker.focus(new ExternalMapPathTiles.PathTile(limit / 2 + 1, 0));
        Minecraft.getInstance().awaitCallback();
        Minecraft.getInstance().drain();
        var update = applied.get(1).get(0);
        check(update.pathTiles().size() == 1 && update.changedTiles().size() == 2, "Unchanged tiles rebaked");
    }

    private static void boundedAcrossScopesAndTravel() throws Exception {
        int limit = ExternalMapOverlayBaker.MAX_TILES;
        List<ExternalMapOverlayData.NetworkOverlay> networks = new ArrayList<>();
        for (int i = 0; i < 1024; i++) networks.add(network(new UUID(1, i), "tile-" + i, "marker"));
        Set<UUID> displayed = new java.util.HashSet<>();
        var baker = new ExternalMapOverlayBaker(updates -> {
            int count = updates.stream().mapToInt(update -> update.pathTiles().size()).sum();
            check(count <= limit, "Outstanding tile images exceeded budget");
            for (var update : updates) {
                if (!update.changedTiles().isEmpty()) displayed.remove(update.network().id());
            }
            for (var update : updates) {
                if (!update.pathTiles().isEmpty()) displayed.add(update.network().id());
            }
            check(displayed.size() == limit, "Displayed tile limit or refill failed");
        });
        int before = ExternalMapPathTiles.bakeCalls;
        baker.refresh(new ExternalMapOverlayData(networks, List.of(), true));
        Minecraft.getInstance().awaitCallback();
        Minecraft.getInstance().drain();
        check(ExternalMapPathTiles.bakeCalls - before == limit, "Allocated images before trimming");
        check(displayed.contains(new UUID(1, 0)) && !displayed.contains(new UUID(1, 1023)), "Initial selection");
        baker.focus(new ExternalMapPathTiles.PathTile(1023, 0));
        Minecraft.getInstance().awaitCallback();
        Minecraft.getInstance().drain();
        check(displayed.contains(new UUID(1, 1023)) && !displayed.contains(new UUID(1, 0)), "Movement eviction");
        displayed.remove(new UUID(1, 1023));
        baker.refresh(new ExternalMapOverlayData(List.of(), List.of(new UUID(1, 1023)), false));
        Minecraft.getInstance().awaitCallback();
        Minecraft.getInstance().drain();
        check(displayed.contains(new UUID(1, 1023 - limit)), "Deletion did not free a slot");
    }

    private static ExternalMapOverlayBaker claimingBaker(List<List<ExternalMapOverlayBaker.Update>> applied) {
        return new ExternalMapOverlayBaker(updates -> {
            updates.forEach(update -> update.pathTiles().forEach(ExternalMapPathTiles.BakedPathTile::claim));
            applied.add(updates);
        });
    }

    private static ExternalMapOverlayData delta(ExternalMapOverlayData.NetworkOverlay network) {
        return new ExternalMapOverlayData(List.of(network), List.of(), false);
    }

    private static ExternalMapOverlayData.NetworkOverlay network(UUID id, String nodes, String markers) {
        return new ExternalMapOverlayData.NetworkOverlay(id, Map.of(new BlockPos(0, 0, 0), new MapNodeInfo(nodes)), markers);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
