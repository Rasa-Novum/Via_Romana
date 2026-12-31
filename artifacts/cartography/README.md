# Cartography

Terrain preparation, streaming and rendering for [all supported targets](../../README.md#development-targets). Requires Rosetta. Via Romana bundles the matching jar.

`net.rasanovum.cartography:cartography-<target>:0.1.1` · `https://raw.githubusercontent.com/Rasa-Novum/Via_Romana/maven/` · `publishCartographyMavenArtifacts` / `:cartography:<target>:publishToMavenLocal`

## Preparing terrain

1. During common initialization, call `Cartography.configure(settings)` if you need custom sampling or storage. One settings object applies to all sources. Each dimension has one store.
2. Register a `MapSource` with `TerrainStreamService.addSource(source)`. Use `MapSource.regions(policy)` for a per-player check or `MapSource.allPrepared()` for public terrain. `setSource` replaces every source.
3. On the server thread, call `ServerMaps.prepare(level, areas)` with a collection of `MapCoverage` for biome terrain. Use `prepare(level, areas, detail, regenerateCoarse)` with `new MapDetail().addChunk(x, z)` for a selected chunk inside the coverage. The future tracks preparation. Let workers finish without blocking the server tick.
4. To change sampling during play, call `Cartography.reload(server, settings)` on the server thread and request preparation again. Changing the storage namespace requires a new session.

Any source can grant access to a whole region. Supply a monotonic `authorizationRevision(level)` covering all players, or return `-1` for dynamic checks. Revocation stops access through the stream but leaves downloaded bytes on disk.

The library handles connections, dimension changes, ticks, shader registration and shutdown. Applications supply their own areas and overlays. See the [terrain-only consumer](src/test/java/example/TerrainOnlyConsumer.java).

## Client views

- Create a `MapSurface` with `MapViewportConfig.fitted()`, `minimap(x, z, zoom)` or `embeddedCover(...)`. Call `setBounds` and render a `new MapScene(area)`. A style supplier can change the appearance without rebuilding terrain. Via Romana maps `display_all_blocks`, `map_refresh_interval` and `map_color_overrides` to `MapSettings` in the `via_romana` namespace.
- Add layers with `addOverlay`. `render` shares the terrain clip and fade. `renderUnclipped` draws UI above it. Forward screen coordinates to `pan`, `scroll` and `click`. Clicks reach the last overlay first.
- For animated maps, use `context.renderer().revealedAt(context.progress()).test(pos)` instead of `revealedPositions(progress).contains(pos)`. Only positions in the scene can be revealed.
- Use `scene.paths().size()` for the segment count and `scene.paths().maxWave()` for the last wave. The list-based constructors derive it from marker waves. Implement `MapScene.Paths` for indexed geometry or a custom maximum.
- Replace `scene.lines()` with `scene.paths().visit(Float.POSITIVE_INFINITY, (segment, waveA, waveB) -> { ... })` to inspect every road. A finite argument is a wave number, not normalized progress. Replace `scene.waves()` visibility checks with `scene.revealedAt(progress).test(pos)`.
- Call `suspend()` while hidden and `close()` when discarding an owned surface. Pair `MapSurface.acquireScreen(...)` with `releaseScreen()` for a cached screen. Views share tiles and decoded terrain, each with its own camera.

## Vector overlays

Use world X/Z for persistent paths. This example draws a railway with a width between 2 and 7 GUI pixels.

```java
var route = MapVectorPath.builder().moveTo(100, 200)
        .cubicTo(140, 200, 160, 260, 200, 260).build();
var track = new MapVectorLayer(route, new MapVectorStyle(
        new MapVectorStyle.Stroke(0xff534130,
                MapVectorStyle.Width.worldScaled(3, 2, 7),
                MapVectorStyle.Pattern.rail(9, 2)), 0));
```

Pass layers as the fifth `MapScene` argument or call `context.drawWorldVectors(List.of(track))` from an overlay. Use `drawScreenVectors` for GUI coordinates.

Styles use straight ARGB and GUI-pixel pattern spacing. Call `withPixelated(false)` for smooth edges. Fills support simple convex and concave contours without holes or self-intersections. Panning reuses flattened geometry at the same scale.

## Storage and budgets

Server workers read Anvil data. The server thread samples live chunks and resolves world-dependent colours. `BiomeGpuBake` can resolve biome IDs on the GPU with a CPU fallback. `BiomeRaster` produces the terrain pixels.

| Data | Location or limit |
| --- | --- |
| Server MVStore | `<dimension>/<namespace>/map/v8/source-v8.mv` |
| Client cache | `<namespace>/cache-v8` |
| Cached payloads on disk | 1,536 MiB, including up to 160 MiB of fine detail |
| Compaction target | 2,048 MiB |
| Decoded regional mips | 32 MiB |
| Pending client receives | 8 MiB |
| Server read-ahead | 16 MiB shared |

`TerrainProjection` and `TerrainTileStage` prepare authorized tiles on the worker. `TerrainAtlas` and `TerrainPageTable` manage GPU residency separately from disk, decoded RAM and network queues.

The shared terrain atlas starts with two rows during GPU warmup. With the default 14 columns, each row uses about 14.4 MiB across four RGBA8 textures. Growth doubles the height up to the configured limit, preserving tile positions. The old and new textures coexist briefly during each resize. Disconnecting releases the atlas.

Call `ClientMapManager.getInstance().tiles().setMaxRows(rows)` on world join before publishing tiles. Via Romana exposes this as **Max Terrain Atlas Rows** (2–14, default 14). Lower limits can select coarser terrain for a wide view.

The `cartography` channel uses `map_manifest_v11_s2c`, `map_section_request_v2` and `map_section_v2`. Use matching client and server builds.
