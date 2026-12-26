# Via Romana 3.0.0 Changelog

### Features
- **Expanded Minecraft version support:** Added ports for **1.18.2** / **1.19.2** (Forge), and **26.1 / 26.2 / 26.3** (Fabric & NeoForge), alongside existing **1.20.1** (Fabric & Forge) and **1.21.1** (Fabric & NeoForge).
- Via Romana now bundles Rosetta Library, MidnightLib, Cartography, Nexus and H2 MVStore. Fabric still requires Fabric API. Data Anchor, Moonlight Lib, Common Network and Surveyor Map Framework are no longer required.
- **Hierarchical Destination Groups:** Organize destinations into nested groups independently of physical path components, with custom emblems (including banner support), coloured map halos, capital selection, and three-tier governance (`Open`, `Protected`, `Closed`) via `/via_romana groups` ([#107](https://github.com/RasaNovum/Via_Romana/issues/107)).
- **High-Resolution Exploration & Teleport Maps:**
  - Block-resolution terrain maps with zoom, pan, smooth camera movement, and automatic LoD transitions to coarser biome/terrain views when zoomed out.
  - Volumetric cloud layer with dynamic shadows, weather-reactive atmosphere, world-time lighting, and Bayer-dithered coastal transitions for fog-of-war (configurable cloud density, render scale, and LoD threshold).
  - Renders non-collision surface blocks such as grass and snow (toggleable via `display_all_blocks`), plus configurable `map_color_overrides`.
  - Ceiling-piercing cavern scan for Nether and other ceiling dimensions.
  - Added F3 debug info for map LoD tiles.
- **Travel Modes, Auto-Walk & Travel Costs:**
  - Added **Auto-Walk** (`Ctrl`-click or `travel_mode = IMMERSIVE`) as an immersive physical alternative to teleportation, complete with mounted travel, uphill waypoint handling, camera pitch alignment, freelook, and destination/distance HUD display.
  - Added `travel_mode` (`TELEPORT`, `IMMERSIVE`, `NONE`) so servers and modpacks can restrict or disable fast travel while keeping roads, charting, and speed boosts ([#120](https://github.com/RasaNovum/Via_Romana/issues/120), [#123](https://github.com/RasaNovum/Via_Romana/issues/123)).
  - Added optional XP-level `travel_cost` and `distance_cost_minimum_levels` configuration ([#2](https://github.com/RasaNovum/Via_Romana/issues/2), [#120](https://github.com/RasaNovum/Via_Romana/issues/120)).
- **Direct Warp Blocks:** Added dedicated Warp Blocks that can be linked and unlinked directly as fast-travel endpoints alongside signs.
- **Path Ownership, Permissions & Synced Server Config:**
  - Added node ownership tracking, path protection, and `/via_romana paths claim <player> [overwrite]` for claiming legacy/unowned paths.
  - Added fine-grained synced permission nodes (`via_romana.charting`, `via_romana.path.edit`, `via_romana.path.edit_any`, `via_romana.link`, `via_romana.teleport`, `via_romana.group.create_root`, `via_romana.group.admin`, and command permissions) powered by Rosetta Permissions (with Fabric Permissions API support on Fabric).
  - Migrated server-managed settings to Rosetta Config with live client synchronization.
- **Custom Datapack Destination Icons:** Added support for adding custom destination marker icons via datapacks with automatic client asset synchronization ([#109](https://github.com/RasaNovum/Via_Romana/issues/109)).
- **Companion & Mount Travel:** Mounted entities now receive path proximity speed boosts ([#108](https://github.com/RasaNovum/Via_Romana/issues/108), [#114](https://github.com/RasaNovum/Via_Romana/issues/114)), and mounts, passengers, and companions travel alongside players.
- **Reorganized Commands:** Streamlined command structure under `/via_romana` (`groups`, `paths clear|claim`, `map refresh [terrain|biomes]`, `config reload`).
- **New Translations:** Added French (`fr_fr`) thanks to `@3zmana` ([#121](https://github.com/RasaNovum/Via_Romana/pull/121)) and German (`de_de`) thanks to `@SodaSyrup` ([#127](https://github.com/RasaNovum/Via_Romana/pull/127)).

### Mod Compatibility & Integrations
- **JourneyMap & Xaero's World Map:** Added native charted-path and destination overlays for both JourneyMap and Xaero's World Map ([#95](https://github.com/RasaNovum/Via_Romana/issues/95)).
- **AstikorCarts & NiftyCarts:** Resolved mount-pulled carts being left behind on teleport ([#83](https://github.com/RasaNovum/Via_Romana/issues/83)).
- **Supplementaries:** Added built-in warp-block support for Supplementaries Doormats and Way Signs / Sign Posts ([#102](https://github.com/RasaNovum/Via_Romana/issues/102)).
- **FTB Chunks & Claim Mods:** Allowed opening and interacting with Via Romana travel maps inside claimed chunks ([#38](https://github.com/RasaNovum/Via_Romana/issues/38)).
- **Shader & Rendering Compatibility:** Improved Iris/Oculus shader compatibility, fixed vignette and fade overlay alpha-cutout rings with ImmediatelyFast, and added Candlelit map tint integration.

### Changes & Performance
- **Map Architecture Overhaul:**
  - Terrain preparation now samples live chunks and reads saved Anvil region files directly on background workers without force-loading chunks.
  - Replaced hard-coded biome colours with automatic world and dimension-aware biome profiling (with GPU processing where supported and CPU fallback).
  - Added shared GPU texture residency, per-region H2 MVStore disk caching, visibility-prioritized uploads, startup pre-warming, and reduced tile invalidation for dramatically faster map opening and panning.
  - Improved fluid rendering with sampled block colours, water tinting, and depth shading.
- **Node & Path Rendering:**
  - Added frustum culling (~50% faster node rendering), batched destination markers, eye-relative node fading, dynamic connection ribbon animations, and smooth colour transitions between normal and temporary nodes.
  - Stopping branch deletion at linked destination nodes prevents accidental unlinking.
  - Optional `remove_node_on_invalid_path` setting automatically removes nodes when underlying infrastructure blocks are broken.
- **2.x Migration:** Added automatic migration for legacy 2.x path data and configuration files.
- Extracted [Nexus](artifacts/nexus/README.md) for graphs and [Cartography](artifacts/cartography/README.md) for maps. Addons can define charting modes, node types, path edits, destination pickers and presentations, groups, travel executors and rules, and path encounters ([#77](https://github.com/RasaNovum/Via_Romana/issues/77), [#119](https://github.com/RasaNovum/Via_Romana/issues/119)).

### Fixes
- **Safe Teleport Landing:** Added full collision, headroom (including mount + rider height), and hazard checks (lava, fire, cactus, magma, campfires, berry bushes, wither roses, powder snow, dripstone) so randomized teleport landing can no longer place players inside solid blocks or hazards ([#125](https://github.com/RasaNovum/Via_Romana/issues/125)).
- **Server-Authoritative Travel Validation:** Hardened `TeleportRequestC2S`, charting, and group mutations with full server-side source/destination, distance, permission, fatigue, and network validation ([#124](https://github.com/RasaNovum/Via_Romana/issues/124)).
- **Dedicated Server Stability:** Fixed client-only `Screen` class loading during common packet registration on dedicated servers across Fabric, Forge, and NeoForge.
- **Traveller's Fatigue Persistence:** Prevented Traveller's Fatigue from being cleared by drinking milk or dying ([#30](https://github.com/RasaNovum/Via_Romana/issues/30), [#78](https://github.com/RasaNovum/Via_Romana/issues/78)).
- **Large Network Sync:** Chunked topology and map packet streaming to eliminate `NbtAccounterException` / packet-too-large disconnects on massive road networks ([#112](https://github.com/RasaNovum/Via_Romana/issues/112)).
- **Path Speed FOV Regression:** Fixed path speed boosts causing inverted/reduced FOV on 1.20.1 and cleaned up speed modifiers reliably on disconnect ([#103](https://github.com/RasaNovum/Via_Romana/issues/103)).
- **Memory & Worker Cleanup:** Fixed integrated server and map worker retention after leaving a singleplayer world ([#122](https://github.com/RasaNovum/Via_Romana/issues/122)).
- **Log Spam & Stability:** Eliminated `"chunks were allowed but had no pixel data"` log spam ([#110](https://github.com/RasaNovum/Via_Romana/issues/110)), fixed Data Anchor / Surveyor / Moonlight incompatibility crashes by removing those dependencies ([#89](https://github.com/RasaNovum/Via_Romana/issues/89), [#94](https://github.com/RasaNovum/Via_Romana/issues/94), [#98](https://github.com/RasaNovum/Via_Romana/issues/98), [#104](https://github.com/RasaNovum/Via_Romana/issues/104), [#116](https://github.com/RasaNovum/Via_Romana/issues/116)), fixed client disconnect packet NPEs on Fabric 1.21+, fixed shield-blocking fast travel on 1.19.2 ([#99](https://github.com/RasaNovum/Via_Romana/issues/99)), and disabled repeated tutorial toasts across server restarts.
