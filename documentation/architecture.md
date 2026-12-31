# Via Romana architecture

Via Romana owns charting, sign links, groups and travel. It bundles [Nexus](../artifacts/nexus/README.md) for the graph and [Cartography](../artifacts/cartography/README.md) for terrain.

## Startup and packets

Loader entrypoints call `ViaRomana.bootstrap` to register permissions, graph actions, groups, travel defaults, assets and content. Client setup installs pickers, overlays and renderers separately.

- [PacketRegistration.initCommon](../src/main/java/net/rasanovum/viaromana/network/PacketRegistration.java) registers server handlers and clientbound decoders on Via Romana's Rosetta channel. `ClientPacketHandlers.register()` binds UI handlers on the client so dedicated servers never load screen classes.
- At join, `DestinationModeS2C` tells the client whether ordinary signs can open from the synchronized graph. Local and server discovery both produce [DestinationOption](api/destinations/presentation.md#pickers) records. The server revalidates travel when the player selects one.
- Server-discovered options arrive in consecutive `DestinationResponseS2C` pages for one network. These responses and `GroupStore` use `PacketPages.split` to fit entries and framing within 512 KiB. Groups arrive parent first, with follow-up pages applied as upserts.
- Nexus uses the same `PacketPages.MAX_BYTES` limit for graph slices. The disk codec for `BufferCodec.nbt` reads and writes compounds through Rosetta's `NbtStreams`.

## Graph and groups

[PathNetwork.TYPE](../src/main/java/net/rasanovum/viaromana/path/PathNetwork.java) binds `via_romana:paths` to a level attachment. `PathGraph` extends `NetworkGraph<Node>` with edit permissions and cached physical scopes. A packed position identifies a node within one dimension.

| Record | Stored value | Lookup |
| --- | --- | --- |
| `DESTINATION` | Sign position, private owner and editable settings | Unique `SIGN` and non-unique `GROUP` indexes |
| `OWNER` | Creator UUID | Palette of repeated values |

Graph writes update indexes, dirty the attachment and publish changes. When a player lacks access to a destination, the replica omits both records unless the player has group admin permission. The physical node remains visible.

`GroupStore` saves the dimension's hierarchy separately. A destination holds a group UUID and optional fallback name. `ClientGraphContext` combines the synced hierarchy with the graph for display. Group membership never joins physical components.

### Importing 2.x paths

[LegacyPathData](../src/main/java/net/rasanovum/viaromana/migration/LegacyPathData.java) runs only when the current attachment is absent. Even an empty attachment takes precedence.

1. Look for `data/viaromana:path_graph` inside the dimension's `data/dataanchor_saved_tracked_data.dat`. If absent in the Overworld, try `data/viaromana_paths.dat`.
2. Read the gzip stream with `NbtStreams.readCompound` under a 128 MiB limit. A missing node list or more than 500,000 entries disables the graph for that dimension until restart.
3. Skip missing, zero or duplicate positions, duplicate signs, self-links and missing endpoints. Restore missing reverse edges before reconstructing components. Missing quality defaults to 1.
4. Save through the current attachment. The original file stays untouched. Private signs keep their owners. Ownerless private signs remain inaccessible, and imported nodes stay unclaimed.

## Charting and travel

- `ChartingSession` holds proposals separately from the replica. `ChartingService.EDIT` validates visits, prepares addon records and sign links, then commits them with the path. Only the matching acknowledgement clears a pending edit.
- The client requests a graph snapshot per level session. `MinecraftNetwork` ignores stale sessions. Nexus prepares large topology batches on a single worker and publishes them on the client in packet order. Edit acknowledgements wait for preceding publications. `whenReady()` completes after listeners run, even for an empty graph. World changes cancel pending waits.
- `TravelService` resolves the departure, checks destinations and filters, then selects an executor before validating rules. `TeleportJourneys` rechecks delayed departures. Nexus handles walking input and camera cleanup. See [travel](api/travel/README.md).

## Terrain and overlays

Cartography shares terrain per dimension. Any registered source, including `PathMaps.SOURCE`, can authorize a region. Topology changes schedule preparation for affected scopes.

Via Romana copies packed adjacency on the client thread and builds map nodes on the scene worker. With a registered road style provider, the client evaluates edges before handoff and compares styles again on record changes. Without a provider, sign edits retain the cached road geometry.

Each path graph retains one ordered list of destination candidates for the last network visited. Discovery and map projection share it until the next graph change. They read current metadata and apply their own visibility rules. Access signs and grouped departures can contribute to an outline without being selectable.

Keep world access and live graph views on the owning game thread. Hand detached snapshots to bounded workers. Disk, decoded RAM, GPU textures and queued work have [separate budgets](../artifacts/cartography/README.md#storage-and-budgets).
