# Via Romapa

An optional fullscreen exploration map and minimap. Requires [Cartography](../cartography/README.md), Rosetta core, networking and config, and MidnightLib. Fabric also requires Fabric API. Via Romana and Nexus are optional.

`net.rasanovum.viaromapa:via-romapa-<target>:0.1.0` · `:via-romapa:<target>:build` · [Targets](../../README.md#development-targets)

## Exploration

Press **M** to open the fullscreen map. `ViaRomapaService` prewarms nearby terrain and limits viewport requests by exploration quota, rate and preparation backlog. Each dimension stores player histories in `via_romapa/explored/<player-uuid>.dat`.

`ViaRomapaService.SOURCE` authorizes explored regions. Other Cartography sources can grant access to the same terrain.

**`/viaromapa reset` clears the current dimension's exploration histories and shared terrain**, including terrain used by other sources. It resets connected client caches and requires `viaromapa.command.reset` (default operator level 2).

## Configuration

MidnightLib stores these settings in `config/via_romapa.json`.

| Setting | Default | Effect |
| --- | --- | --- |
| `cloud_density` | `0.85` | Set to zero to disable clouds |
| `cloud_render_scale` | `1.0` | Cloud rendering resolution |
| `map_lod_threshold` | `0.4` | Terrain level-of-detail threshold |
| `weather_rendering` | `true` | Weather effects |
| `show_coordinates_tooltip` | `true` | Fullscreen coordinate tooltip |
| `minimap_enabled` | `true` | Show the HUD map |
| `minimap_zoom_level` | `1.25` | Zoom from 0.5 to 4 |
| `minimap_size` | `128` | Side length from 64 to 256 GUI pixels |
| `minimap_corner` | `TOP_RIGHT` | `TOP_LEFT`, `TOP_RIGHT`, `BOTTOM_LEFT` or `BOTTOM_RIGHT` |

## Client overlays

Call `ViaRomapaClient.addOverlay(overlay)` on the client thread for both maps. Pass `MapKind.WORLD_MAP` or `MapKind.MINIMAP` as the first argument to target one view. `removeOverlay(overlay)` removes that instance from both.

Via Romana uses this hook for charted paths, charting previews and destinations.
