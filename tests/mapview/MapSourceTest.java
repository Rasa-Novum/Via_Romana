import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.MapSettings;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.map.*;
import net.rasanovum.cartography.network.packets.*;
import net.rasanovum.rosetta.network.RosettaNetwork;

/** Real source/stream publication with controlled game and storage boundaries; no graph exists. */
public final class MapSourceTest {
    public static void main(String[] args) throws Exception {
        ServerLevel level = new ServerLevel();
        ServerPlayer player = new ServerPlayer(level);
        level.players.add(player);
        MapArea publicArea = new MapArea(level.dimension(), UUID.randomUUID(), 0, 0, 255, 255);
        MapArea privateArea = new MapArea(level.dimension(), UUID.randomUUID(), 8192, 0, 8447, 255);
        boolean[] permitted = { false };
        boolean[] oversized = { false };
        MapArea huge = new MapArea(level.dimension(), UUID.randomUUID(), -30_000_000, -30_000_000, 30_000_000, 30_000_000);
        TerrainStreamService.setSource(MapSource.regions((lvl, viewer, x, z) -> {
            if (oversized[0]) return boundedRegions(List.of(publicArea, privateArea, huge)).contains(MapRegionVersion.key(x, z));
            return publicArea.coverage().intersectsRegion(x, z)
                    || permitted[0] && privateArea.coverage().intersectsRegion(x, z);
        }));
        level.manager.regions.put(0L, new MapRegionVersion(0, 0, 1, 1, true));
        level.manager.regions.put(16L, new MapRegionVersion(16, 0, 1, 1, true));
        TerrainStreamService.syncPlayer(player);
        TerrainStreamService.tick(level);
        MapManifestS2C initial = lastManifest();
        check(RosettaNetwork.sent.size() == 1, "Packed raster manifests require no biome palette delivery");
        check(
                initial.regions().size() == 1 && initial.regions().get(0).x() == 0,
                "Denied area's regions are not published");
        int messages = RosettaNetwork.sent.size();
        TerrainStreamService.tick(level);
        check(RosettaNetwork.sent.size() == messages, "Filtered manifests do not republish each tick");

        permitted[0] = true;
        TerrainStreamService.tick(level);
        MapManifestS2C granted = lastManifest();
        check(
                granted.epoch() > initial.epoch() && granted.regions().size() == 2,
                "Permission changes publish new coverage");
        permitted[0] = false;
        TerrainStreamService.tick(level);
        check(lastManifest().regions().size() == 1, "Revocation removes private regions");
        level.manager.regions.put(0L, new MapRegionVersion(0, 0, 2, 2, true));
        level.manager.revision++;
        TerrainStreamService.tick(level);
        check(lastManifest().regions().get(0).terrain() == 2, "Filtered consumers receive updated terrain generations");
        messages = RosettaNetwork.sent.size();
        TerrainStreamService.tick(level);
        check(messages == RosettaNetwork.sent.size(), "Settled generation is not republished");

        MapManifestS2C visible = lastManifest();
        TerrainStreamService.setRate(player, 0);
        TerrainStreamService.requestSections(level, player, new MapSectionRequestC2S(visible.epoch(), 1,
                List.of(new MapSectionRequestC2S.Entry(0, 0, 0, 2))));
        Object activeQueue = deliveryField(player, "queue");
        check(activeQueue != null, "Visible terrain starts an active delivery");
        TerrainStreamService.requestSections(level, player, new MapSectionRequestC2S(visible.epoch(), 1,
                List.of(new MapSectionRequestC2S.Entry(16, 0, 0, 2))));
        check(deliveryField(player, "queue") == activeQueue, "Old batch cannot restart delivery");
        long manifestCount = manifestCount();
        level.manager.regions.put(16L, new MapRegionVersion(16, 0, 2, 2, true));
        level.manager.revision++;
        TerrainStreamService.tick(level);
        check(manifestCount() == manifestCount && lastManifest().epoch() == visible.epoch(),
                "Hidden terrain changes do not republish the visible manifest");
        check(deliveryField(player, "queue") == activeQueue, "Hidden changes keep active delivery");

        level.manager.regions.put(0L, new MapRegionVersion(0, 0, 3, 3, true));
        level.manager.revision++;
        TerrainStreamService.tick(level);
        MapManifestS2C updated = RosettaNetwork.sent.stream().filter(MapManifestS2C.class::isInstance)
                .map(MapManifestS2C.class::cast).filter(MapManifestS2C::delta).reduce((a, b) -> b).orElseThrow();
        check(updated.epoch() == visible.epoch() && updated.regions().get(0).terrain() == 3,
                "Visible terrain changes send a same-epoch delta");
        permitted[0] = true;
        TerrainStreamService.tick(level);
        permitted[0] = false;
        TerrainStreamService.tick(level);
        var removed = RosettaNetwork.sent.stream().filter(MapManifestS2C.class::isInstance)
                .map(MapManifestS2C.class::cast).filter(MapManifestS2C::delta).reduce((a, b) -> b).orElseThrow();
        check(removed.epoch() == visible.epoch() && removed.removed().equals(List.of(16L)),
                "Revocation uses a same-epoch delta");

        var replacement = new net.rasanovum.cartography.map.storage.ServerMapManager();
        replacement.regions.putAll(level.manager.regions);
        level.manager = replacement;
        TerrainStreamService.tick(level);
        MapManifestS2C replaced = lastManifest();
        check(replaced.epoch() > updated.epoch() && replaced.world().equals(replacement.world()),
                "Manager replacement republishes even when region generations match");
        TerrainStreamService.resetPlayerCache(player);
        TerrainStreamService.tick(level);
        check(lastManifest().reset() && lastManifest().epoch() > replaced.epoch(),
                "Explicit reset republishes after reconnect state is cleared");

        var budgetField = TerrainStreamService.class.getDeclaredField("READ_AHEAD");
        budgetField.setAccessible(true);
        var budget = (TerrainStreamQueue.Budget) budgetField.get(null);
        check(budget.bytes() == 0, "Reset releases previous queued and sending planes");
        TerrainStreamService.setRate(player, 1);
        TerrainStreamService.requestSections(level, player, new MapSectionRequestC2S(lastManifest().epoch(), 1,
                List.of(new MapSectionRequestC2S.Entry(0, 0, 0, 3))));
        TerrainStreamService.tick(level);
        var sending = (TerrainStreamQueue.Section) deliveryField(player, "section");
        int offset = (int) deliveryField(player, "offset");
        check(sending != null && offset > 0 && offset < sending.bytes().length, "Fixture must stop mid-plane");
        check(budget.bytes() >= sending.bytes().length, "Partially sent data remains reserved");
        ServerPlayer respawned = new ServerPlayer(level, player.getUUID());
        level.players.set(0, respawned);
        int sentBeforeRespawn = RosettaNetwork.sent.size();
        level.getServer().tick++;
        TerrainStreamService.tick(level);
        check(deliveryField(respawned, "player") == respawned, "Respawn drops the old player reference");
        check(deliveryField(respawned, "section") == sending, "Same-dimension respawn preserves the in-flight plane");
        check((int) deliveryField(respawned, "offset") > offset, "Replacement player receives the next fragment");
        check(RosettaNetwork.sent.size() > sentBeforeRespawn,
                "Respawn streams without taking new leases");
        check(!TerrainStreamService.isCurrentPlayer(player), "A replaced player cannot execute deferred join");
        TerrainStreamService.clearPlayer(player);
        check(deliveryField(respawned, "section") == sending, "A stale leave does not cancel the live player's delivery");

        ServerLevel other = new ServerLevel();
        other.name = "other";
        ServerPlayer moved = new ServerPlayer(other, player.getUUID());
        level.players.clear();
        other.players.add(moved);
        TerrainStreamService.tick(other);
        check(deliveryField(moved, "level") == other, "Cross-dimension respawn rebinds the delivery");
        check(budget.bytes() == 0,
                "Cross-dimension respawn releases old leases and read-ahead");
        TerrainStreamService.resetPlayerCache(moved);
        check(budget.bytes() == 0, "Repeated cancellation cannot release bytes twice");

        oversized[0] = true;
        TerrainStreamService.tick(level);
        var testPlayer = new ServerPlayer(level);
        level.players.add(testPlayer);
        TerrainStreamService.syncPlayer(testPlayer);
        TerrainStreamService.tick(level);
        check(lastManifest().regions().isEmpty(), "Oversized coverage yields an empty authorized manifest");
        oversized[0] = false;
        TerrainStreamService.tick(level);
        check(lastManifest().regions().size() == 1, "Valid coverage streams after oversized coverage is removed");

        MapScene terrainOnly = new MapScene(publicArea);
        check(terrainOnly.paths().size() == 0 && terrainOnly.clearings().isEmpty(), "A terrain scene needs no nodes");
        List<MapScene.Line> lines = new ArrayList<>();
        BlockPos a = new BlockPos(0, 0, 0);
        BlockPos b = new BlockPos(16, 0, 0);
        MapScene.Line defaultLine = new MapScene.Line(a, b, 0, 1);
        MapScene.Line coloredLine = defaultLine.withColor(0x123456);
        check(
                defaultLine.color() == MapScene.Line.DEFAULT_COLOR && coloredLine.color() == 0x123456,
                "Lines default to MapStyle color and support per-line RGB override");
        lines.add(coloredLine);
        MapScene overlay = new MapScene(publicArea, lines, List.of(a), Map.of(a, 0, b, 1));
        check(!terrainOnly.revealedAt(1).test(a), "Empty scenes reveal no markers");
        var sparse = new MapScene(publicArea, lines, List.of(a), Map.of(a, -1, b, 7));
        check(sparse.paths().maxWave() == 7 && sparse.revealedAt(0).test(a), "Nonpositive waves reveal immediately");
        check(!sparse.revealedAt(.999f).test(b) && sparse.revealedAt(1).test(b), "Last wave waits for full reveal");
        check(!sparse.revealedAt(1).test(new BlockPos(10, 5, 3)), "Missing nodes stay hidden");
        lines.clear();
        check(overlay.paths().size() == 1, "Scene inputs are detached from caller collections");
        List<MapScene.Segment> visibleLines = new ArrayList<>();
        overlay.paths().visit(0, (edge, from, to) -> visibleLines.add(edge));
        check(visibleLines.isEmpty(), "Static lines leaked before the first wave");
        overlay.paths().visit(0.5f, (edge, from, to) -> visibleLines.add(edge));
        check(visibleLines.equals(List.of(coloredLine)), "Static path visitor dropped line color");
        MapArea boundsOnly = new MapArea(level.dimension(), 0, 0, 255, 255);
        check(
                boundsOnly.equals(new MapArea(level.dimension(), 0, 0, 255, 255)),
                "Bounds-only MapArea derives deterministic identity from coordinates");
        TerrainStreamService.clear();

        // Halo regions required by WaterInfluence.SUPPORT_BLOCKS must be authorized alongside the area's interior.
        ServerLevel haloLevel = new ServerLevel();
        ServerPlayer haloPlayer = new ServerPlayer(haloLevel);
        haloLevel.players.add(haloPlayer);
        MapArea borderArea = new MapArea(haloLevel.dimension(), UUID.randomUUID(), 0, 0, 255, 255);
        haloLevel.manager.regions.put(MapRegionVersion.key(0, 0), new MapRegionVersion(0, 0, 1, 1, true));
        haloLevel.manager.regions.put(MapRegionVersion.key(-1, 0), new MapRegionVersion(-1, 0, 1, 1, true));
        haloLevel.manager.regions.put(MapRegionVersion.key(16, 0), new MapRegionVersion(16, 0, 1, 1, true));
        TerrainStreamService.setSource(MapSource.regions((lvl, viewer, x, z) -> borderArea.coverage().intersectsRegion(x, z)));
        TerrainStreamService.syncPlayer(haloPlayer);
        TerrainStreamService.tick(haloLevel);
        MapManifestS2C haloManifest = lastManifest();
        check(
                haloManifest.regions().size() == 2
                        && haloManifest.regions().stream().anyMatch(r -> r.x() == -1 && r.z() == 0)
                        && haloManifest.regions().stream().noneMatch(r -> r.x() == 16 && r.z() == 0),
                "Padded biome halo regions adjacent to an area must be authorized in the manifest");
        TerrainStreamService.clear();

        // Coords-first region streaming without bounded MapArea catalogs.
        ServerLevel openLevel = new ServerLevel();
        ServerPlayer explorer = new ServerPlayer(openLevel);
        openLevel.players.add(explorer);
        openLevel.manager.regions.put(0L, new MapRegionVersion(0, 0, 1, 1, true));
        openLevel.manager.regions.put(MapRegionVersion.key(5, 0), new MapRegionVersion(5, 0, 1, 1, true));
        TerrainStreamService.setSource(MapSource.regions((lvl, p, rx, rz) -> rx <= 2));
        MapArea boundedArea = new MapArea(openLevel.dimension(), 2560, 0, 2815, 255);
        boolean[] boundedAllowed = { false };
        TerrainStreamService
                .addSource(MapSource.regions((lvl, viewer, x, z) -> boundedAllowed[0] && boundedArea.coverage().intersectsRegion(x, z)));
        TerrainStreamService.syncPlayer(explorer);
        TerrainStreamService.tick(openLevel);
        MapManifestS2C openManifest = lastManifest();
        check(
                openManifest.regions().size() == 1 && openManifest.regions().get(0).x() == 0,
                "Coords-first region policy filters prepared regions without MapArea catalog");
        boundedAllowed[0] = true;
        TerrainStreamService.tick(openLevel);
        MapManifestS2C mixedManifest = lastManifest();
        check(mixedManifest.regions().size() == 2,
                "Bounded and coords-first sources grant their own regions independently");
        check(
                mixedManifest.regions().stream()
                        .anyMatch(r -> r.x() == 5 && r.z() == 0),
                "Mixed coords-first and bounded sources preserve bounded authorization");
        try {
            TerrainStreamService.addSource(MapSource.allPrepared());
            throw new AssertionError("Source registration must be rejected while active");
        } catch (IllegalStateException expected) {
            // Registration is restricted to common initialization.
        }
        TerrainStreamService.clear();

        // Removing a secondary bounded source must preserve regions still authorized by the primary source.
        ServerLevel coexLevel = new ServerLevel();
        ServerPlayer coexPlayer = new ServerPlayer(coexLevel);
        coexLevel.players.add(coexPlayer);
        coexLevel.manager.regions.put(MapRegionVersion.key(0, 0), new MapRegionVersion(0, 0, 1, 1, true));
        coexLevel.manager.regions.put(MapRegionVersion.key(10, 0), new MapRegionVersion(10, 0, 1, 1, true));
        MapArea primaryArea = new MapArea(coexLevel.dimension(), UUID.randomUUID(), 0, 0, 255, 255);
        MapArea secondaryArea = new MapArea(coexLevel.dimension(), UUID.randomUUID(), 5120, 0, 5375, 255);
        boolean[] secondaryOpen = { true };
        MapSource secondarySource = MapSource
                .regions((lvl, viewer, x, z) -> secondaryOpen[0] && secondaryArea.coverage().intersectsRegion(x, z));
        TerrainStreamService.setSource(MapSource.regions((lvl, viewer, x, z) -> primaryArea.coverage().intersectsRegion(x, z)));
        TerrainStreamService.addSource(secondarySource);
        TerrainStreamService.addSource(secondarySource);
        TerrainStreamService.syncPlayer(coexPlayer);
        TerrainStreamService.tick(coexLevel);
        check(lastManifest().regions().size() == 2, "Both primary and secondary bounded sources appear in manifest");
        secondaryOpen[0] = false;
        TerrainStreamService.tick(coexLevel);
        MapManifestS2C afterClose = lastManifest();
        check(
                afterClose.regions().size() == 1 && afterClose.regions().get(0).x() == 0,
                "Closing a secondary demand removes only its own regions while keeping primary regions intact");
        TerrainStreamService.clear();

        // An overflowing extra bounded area must not discard valid coverage from earlier sources.
        ServerLevel overflowLevel = new ServerLevel();
        ServerPlayer overflowPlayer = new ServerPlayer(overflowLevel);
        overflowLevel.players.add(overflowPlayer);
        overflowLevel.manager.regions.put(MapRegionVersion.key(0, 0), new MapRegionVersion(0, 0, 1, 1, true));
        MapArea validArea = new MapArea(overflowLevel.dimension(), UUID.randomUUID(), 0, 0, 255, 255);
        MapArea hugeArea = new MapArea(overflowLevel.dimension(), UUID.randomUUID(), 0, 0, 200_000, 200_000);
        TerrainStreamService.setSource(MapSource.regions((lvl, viewer, x, z) -> validArea.coverage().intersectsRegion(x, z)));
        Set<Long> rejected = boundedRegions(List.of(hugeArea));
        TerrainStreamService.addSource(MapSource.regions((lvl, viewer, x, z) -> rejected.contains(MapRegionVersion.key(x, z))));
        TerrainStreamService.syncPlayer(overflowPlayer);
        TerrainStreamService.tick(overflowLevel);
        check(
                lastManifest().regions().size() == 1 && lastManifest().regions().get(0).x() == 0,
                "Overflowing secondary source area must not wipe valid manifest from earlier sources");
        TerrainStreamService.clear();
        reloadDuringDelivery();
        revisionedAuthorization();
        privateRegions();
        bulkDelta();
        System.out.println(
                "MapSourceTest passed: filtered manifests, coords-first streaming, coexistence, overflow isolation, hidden/visible changes, active delivery, settings reload, manager replacement, reset");
    }

    private static void reloadDuringDelivery() throws Exception {
        var level = new ServerLevel();
        var player = new ServerPlayer(level);
        level.players.add(player);
        level.manager.regions.put(0L, new MapRegionVersion(0, 0, 1, 1, true));
        TerrainStreamService.setSource(MapSource.allPrepared());
        TerrainStreamService.syncPlayer(player);
        TerrainStreamService.tick(level);
        TerrainStreamService.requestSections(level, player, new MapSectionRequestC2S(lastManifest().epoch(), 1,
                List.of(new MapSectionRequestC2S.Entry(0, 0, 0, 1))));
        Object activeQueue = deliveryField(player, "queue");
        check(activeQueue != null, "Reload fixture needs an active delivery");

        var overrides = new ArrayList<>(List.of("minecraft:stone=11"));
        Cartography.server = level.getServer();
        Cartography.settings = new MapSettings("fixture", false, 5, overrides);
        overrides.clear();
        Cartography.reload(level.getServer(), new MapSettings("fixture", false, 5, List.of("minecraft:stone=11")));
        check(!ServerMaps.refresh.isDone(), "Equivalent settings preserve the pending refresh");
        check(deliveryField(player, "queue") == activeQueue, "Equivalent settings preserve the active delivery");

        Cartography.reload(level.getServer(), new MapSettings("fixture", false, 5, List.of()));
        check(ServerMaps.refresh.isCancelled(), "Changed color overrides supersede the pending refresh");
    }

    private static void privateRegions() throws Exception {
        var level = new ServerLevel();
        var owner = new ServerPlayer(level);
        var visitor = new ServerPlayer(level);
        level.players.addAll(List.of(owner, visitor));
        long[] revision = { 0 };
        boolean[] privateDemand = { true };
        TerrainStreamService.setSource(
                MapSource.regions((lvl, viewer, x, z) -> x == 0 || privateDemand[0] && viewer.getUUID().equals(owner.getUUID()) && x == 1,
                        lvl -> revision[0]));
        for (int x = 0; x < 2; x++) {
            var region = new MapRegionVersion(x, 0, 1, 1, true);
            level.manager.regions.put(region.key(), region);
        }
        TerrainStreamService.syncPlayer(owner);
        TerrainStreamService.syncPlayer(visitor);
        TerrainStreamService.tick(level);
        check(((Map<?, ?>) deliveryField(owner, "manifest")).size() == 2, "Owner sees its private minimap region");
        check(((Map<?, ?>) deliveryField(visitor, "manifest")).size() == 1, "Visitor sees only public regions");
        privateDemand[0] = false;
        revision[0]++;
        TerrainStreamService.tick(level);
        check(((Map<?, ?>) deliveryField(owner, "manifest")).size() == 1, "Revocation preserves public coverage");
        TerrainStreamService.clear();
    }

    private static void bulkDelta() {
        var level = new ServerLevel();
        var player = new ServerPlayer(level);
        level.players.add(player);
        TerrainStreamService.setSource(MapSource.allPrepared());
        TerrainStreamService.syncPlayer(player);
        TerrainStreamService.tick(level);
        var initial = lastManifest();
        TerrainStreamService.requestSections(level, player, new MapSectionRequestC2S(initial.epoch(), 1, List.of()));
        int before = RosettaNetwork.sent.size();
        for (int x = 0; x < 1500; x++) {
            var region = new MapRegionVersion(x, 0, 0, 1, false);
            level.manager.regions.put(region.key(), region);
        }
        level.manager.revision++;
        TerrainStreamService.tick(level);
        var packets = RosettaNetwork.sent.subList(before, RosettaNetwork.sent.size());
        check(packets.stream().filter(MapManifestS2C.class::isInstance).map(MapManifestS2C.class::cast)
                .noneMatch(packet -> !packet.delta()), "Bulk ordinary changes must not reset the epoch");
        var deltas = packets.stream().filter(MapManifestS2C.class::isInstance).map(MapManifestS2C.class::cast).filter(MapManifestS2C::delta)
                .toList();
        check(deltas.stream().allMatch(d -> d.epoch() == initial.epoch())
                && deltas.stream().mapToInt(d -> d.regions().size()).sum() == 1500, "Bulk delta preserves every region");
        TerrainStreamService.clear();
    }

    private static void revisionedAuthorization() throws Exception {
        var level = new ServerLevel();
        var player = new ServerPlayer(level);
        level.players.add(player);
        long[] revision = { 0 };
        int[] checks = { 0 };
        boolean[] permitSecond = { true };
        TerrainStreamService.setSource(MapSource.regions((lvl, viewer, x, z) -> {
            checks[0]++;
            return x == 0 || permitSecond[0];
        }, lvl -> revision[0]));
        level.manager.regions.put(0L, new MapRegionVersion(0, 0, 1, 1, true));
        level.manager.regions.put(1L, new MapRegionVersion(1, 0, 1, 1, true));
        TerrainStreamService.syncPlayer(player);
        TerrainStreamService.tick(level);
        var manifest = lastManifest();
        int count = checks[0];
        TerrainStreamService.tick(level);
        check(checks[0] == count, "Unchanged revisioned authorization skips idle scans");
        TerrainStreamService.requestSections(level, player, new MapSectionRequestC2S(manifest.epoch(), 1, List.of()));
        TerrainStreamService.setRate(player, 0);
        TerrainStreamService.requestSections(level, player, new MapSectionRequestC2S(manifest.epoch(), 2,
                List.of(new MapSectionRequestC2S.Entry(1, 0, 0, 1))));
        permitSecond[0] = false;
        revision[0]++;
        TerrainStreamService.tick(level);
        var allowed = (Map<?, ?>) deliveryField(player, "manifest");
        check(!allowed.containsKey(1L), "Authorization revision revokes without publication change");
        TerrainStreamService.setRate(player, 128);
        int before = RosettaNetwork.sent.size();
        level.getServer().tick++;
        TerrainStreamService.tick(level);
        check(RosettaNetwork.sent.subList(before, RosettaNetwork.sent.size()).stream()
                .noneMatch(packet -> packet instanceof MapSectionS2C section && section.total() > 0),
                "Previously read revoked section must never reach the wire");
        TerrainStreamService.clear();
    }

    private static Set<Long> boundedRegions(List<MapArea> areas) {
        try {
            return MapCoverage.union(areas.stream().map(MapArea::coverage).toList());
        } catch (IllegalArgumentException oversized) {
            return Set.of();
        }
    }

    private static Object deliveryField(ServerPlayer player, String name) throws Exception {
        var playersField = TerrainStreamService.class.getDeclaredField("players");
        playersField.setAccessible(true);
        Object delivery = ((Map<?, ?>) playersField.get(null)).get(player.getUUID());
        var field = delivery.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(delivery);
    }

    private static long manifestCount() {
        return RosettaNetwork.sent.stream().filter(MapManifestS2C.class::isInstance).map(MapManifestS2C.class::cast)
                .filter(packet -> !packet.delta()).count();
    }

    private static MapManifestS2C lastManifest() {
        return RosettaNetwork.sent.stream()
                .filter(MapManifestS2C.class::isInstance)
                .map(MapManifestS2C.class::cast).filter(packet -> !packet.delta())
                .reduce((a, b) -> b)
                .orElseThrow();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
