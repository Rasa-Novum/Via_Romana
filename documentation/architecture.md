# Via Romana architecture

Via Romana owns charting, sign links, groups and travel. It bundles [Nexus](../artifacts/nexus/README.md) for the graph and [Cartography](../artifacts/cartography/README.md) for terrain.

## Startup and packets

`ViaRomana.bootstrap` registers common content and services. [PacketRegistration](../src/main/java/net/rasanovum/viaromana/network/PacketRegistration.java) registers Rosetta handlers and decoders. Only the client binds UI handlers.

`DestinationModeS2C` sets the [discovery mode](api/destinations/discovery.md) at join. Graph slices, group updates and destination responses are capped at 512 KiB per page including framing. Groups arrive parent first. Each destination response covers one network.

## Graph and groups

[PathNetwork.TYPE](../src/main/java/net/rasanovum/viaromana/path/PathNetwork.java) attaches `via_romana:paths` to each level. Packed positions identify nodes within a dimension.

| Record | Stored value | Lookup |
| --- | --- | --- |
| `DESTINATION` | Sign position, private owner and editable settings | Unique `SIGN` and non-unique `GROUP` indexes |
| `OWNER` | Creator UUID | Palette of repeated values |

Players without destination access see the physical node only. Group admins receive both records.

`GroupStore` saves each dimension's hierarchy separately. Membership affects display and leaves physical components independent.

### Importing 2.x paths

[LegacyPathData](../src/main/java/net/rasanovum/viaromana/migration/LegacyPathData.java) runs only if the attachment is absent. An empty attachment counts as present.

- The importer reads `data/viaromana:path_graph` from `data/dataanchor_saved_tracked_data.dat`. The Overworld fallback is `data/viaromana_paths.dat`. Original files stay untouched.
- Reads are capped at 128 MiB. A missing node list or over 500,000 entries disables the dimension's graph until restart.
- Import skips missing, zero or duplicate positions, duplicate signs, self-links and missing endpoints. It restores reverse edges and defaults quality to 1.
- Nodes start unclaimed. Private signs retain ownership. Ownerless private signs remain inaccessible.

## Charting and travel

`ChartingSession` holds the draft until [Nexus publishes the edit and acknowledges it](../artifacts/nexus/README.md#replication-and-edits). `ChartingService.EDIT` commits verified visits, addon records and sign links together.

[TravelService](api/travel/README.md) checks each selection on the server. `TeleportJourneys` rechecks delayed departures.

## Terrain and overlays

`PathMaps.SOURCE` authorizes regions. Topology edits schedule [terrain preparation](../artifacts/cartography/README.md#preparing-terrain) for affected networks.

The client snapshots adjacency and [edge styles](api/client/README.md#edge-styles-and-node-colours) before a worker builds geometry. Sign edits reuse geometry when styles stay the same.

Discovery and map projection share the last network's destination list until the graph changes. Each applies its own visibility rules. Access signs and grouped departures can extend group outlines without being selectable.
