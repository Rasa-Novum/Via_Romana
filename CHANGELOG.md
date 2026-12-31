# Via Romana 3.0.4 Changelog

### Compatibility
- Added Fabric and NeoForge support for Minecraft `26.4.x`.
- Updated Rosetta to `0.2.6`, fixing a startup crash on Minecraft `26.3` Fabric.
- Fixed Forge startup crashes caused by incorrect mappings in the map renderer and configuration tooltips.
- **Update clients and servers together.**

### Travel maps
- Signs can open the map without a server round trip when destinations are already synced.
- Map preparation starts while Via Romana searches for reachable destinations.
- The client prepares nearby networks first and limits background terrain work. Road edits received in the same tick share one preparation pass.
- Large network updates reuse unchanged roads and move more work off the client thread. Road connections also use less memory.
- Route searches are faster on long roads between junctions. The reveal animation skips hidden road sections while keeping its original timing.
- The terrain atlas starts at two rows, using about 90% less video memory initially. It grows as needed up to the `Max Terrain Atlas Rows` setting.
- Travel and direct-warp maps keep the last view visible while roads update. Failed updates retry after a short delay.
- Fixed map interactions using stale road or sign data during network updates.
- Fixed missing groups and incorrect destination counts when opening a map from inside a group. Collapsed groups also take less work to draw.
- Group zoom fits the visible map, and destination tooltips show the full group hierarchy.

### Charting and integrations
- Long charted paths use less bandwidth and allocate less memory.
- Xaero’s World Map and JourneyMap can refresh destination markers without rebuilding unchanged roads.
- Fixed slow road updates in Xaero’s World Map and JourneyMap after small edits to large networks.
- Reduced lag when transferring ownership of many nodes on long, straight roads (don't get me started).