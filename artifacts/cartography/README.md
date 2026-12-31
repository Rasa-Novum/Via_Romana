# Cartography

Terrain streaming and rendering for [supported targets](../../README.md#supported-versions). Via Romana bundles Cartography and its dependency, Rosetta.

`net.rasanovum.cartography:cartography-<target>:0.1.1` · `https://raw.githubusercontent.com/Rasa-Novum/Via_Romana/maven/` · `publishCartographyMavenArtifacts` / `:cartography:<target>:publishToMavenLocal`

## Preparing terrain

1. Call `TerrainStreamService.addSource(source)` during common setup. Use `MapSource.regions(policy)` for per-player access or `MapSource.allPrepared()` for public terrain. `setSource` replaces all sources.
2. On the server thread, call `ServerMaps.prepare(level, areas)` with `MapCoverage` regions. For chunk detail, use `prepare(level, areas, new MapDetail().addChunk(x, z), regenerateCoarse)`. Never block a tick on the returned future.

Any source can grant a whole region. Increment `authorizationRevision(level)` whenever any player's access changes, or return `-1` to check every time. Revocation stops streaming but leaves downloaded data on disk.

`Cartography.configure(settings)` sets sampling and storage for all sources at startup. After `Cartography.reload(server, settings)` on the server thread, request preparation again. Changing the storage namespace requires a new session. See the [terrain example](src/test/java/example/TerrainOnlyConsumer.java).

## Client views

Create a `MapSurface` with `MapViewportConfig.fitted()`, `minimap(x, z, zoom)` or `embeddedCover(...)`. Call `setBounds` and render `new MapScene(area)`. Surfaces share terrain and keep separate cameras.

- `addOverlay` registers a layer. `render` shares the terrain clip and fade. `renderUnclipped` draws above it. Forward screen coordinates to `pan`, `scroll` and `click`. The last overlay gets clicks first.
- `scene.revealedAt(progress).test(pos)` checks visibility at normalized progress. In overlays, use `context.renderer().revealedAt(context.progress())`.
- `scene.paths().visit(wave, visitor)` passes each candidate segment and its endpoint waves to the visitor. Use `Float.POSITIVE_INFINITY` for all segments. `size()` counts segments and `maxWave()` gives the final wave.
- `suspend()` pauses a hidden surface. `close()` releases an owned surface. Pair `MapSurface.acquireScreen(...)` with `releaseScreen()` for cached screens.

## Vector overlays

This railway uses world X/Z coordinates and stays 2 to 7 GUI pixels wide.

```java
var route = MapVectorPath.builder().moveTo(100, 200)
        .cubicTo(140, 200, 160, 260, 200, 260).build();
var track = new MapVectorLayer(route, new MapVectorStyle(
        new MapVectorStyle.Stroke(0xff534130,
                MapVectorStyle.Width.worldScaled(3, 2, 7),
                MapVectorStyle.Pattern.rail(9, 2)), 0));
```

Pass layers to `MapScene` or call `context.drawWorldVectors(List.of(track))`. `drawScreenVectors` uses GUI coordinates.

Styles use straight ARGB and GUI-pixel spacing. `withPixelated(false)` smooths edges. Fills accept simple contours without holes or self-intersections.

## Storage and budgets

Workers read Anvil data. The server thread samples live chunks and resolves world-dependent colours.

| Data | Location or limit |
| --- | --- |
| Server MVStore | `<dimension>/<namespace>/map/v8/source-v8.mv` |
| Client cache | `<namespace>/cache-v8` |
| Cached payloads on disk | 1,536 MiB, including up to 160 MiB of fine detail |
| Compaction target | 2,048 MiB |
| Decoded regional mips | 32 MiB |
| Pending client receives | 8 MiB |
| Server read-ahead | 16 MiB shared |

The shared GPU atlas starts at two rows during warmup and doubles up to **Max Terrain Atlas Rows** (2-14, default 14). At 14 columns each row uses about 14.4 MiB. Old and new textures coexist during resize. Disconnecting releases the atlas.

Set `ClientMapManager.getInstance().tiles().setMaxRows(rows)` on join before publishing tiles. Smaller limits can reduce detail at wide zooms.
