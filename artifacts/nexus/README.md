# Nexus

A level-scoped graph with typed records, routes and optional client replication. Via Romana bundles the matching target and Rosetta.

`net.rasanovum.nexus:nexus-<target>:0.1.1` · `https://raw.githubusercontent.com/Rasa-Novum/Via_Romana/maven/` · `publishNexusMavenArtifacts` / `:nexus:<target>:publishToMavenLocal`

## Register a graph

Register on both sides during common setup. A `Waypoint` extends `NetworkNode` with immutable sample data. `detached()` returns a fresh copy without edges. Supply a `BufferCodec<List<Waypoint>>` for samples. Nexus handles edges and records.

```java
NetworkDefinition<Waypoint> definition = new NetworkDefinition<>(
        "example:paths", waypoint -> waypoint.walkable());

RecordType.Index<SignRecord, Long> signIndex =
        new RecordType.Index<>("sign", true, SignRecord::signPosition);
RecordType.Index<SignRecord, UUID> districtIndex =
        new RecordType.Index<>("district", false, SignRecord::district);

RecordType<SignRecord> signs = definition.register(new RecordType<>(
        "example:sign", BufferCodec.nbt(SignRecord::toNbt, SignRecord::fromNbt), true, true, false,
        signIndex, districtIndex), waypoint -> waypoint.supportsSigns());

MinecraftNetwork<Waypoint, NetworkGraph<Waypoint>> paths = new MinecraftNetwork<>(
        RegistryCompat.getLocation("example:paths"),
        () -> new NetworkGraph<>(definition), waypointCodec);
```

Record flags control persistence, replication and value palettes, in order. Keep IDs and codecs stable. Unknown columns are discarded. Index extractors must be pure and return immutable keys. Null skips indexing.

- `BufferCodec.nbt` requires non-null compounds. `BufferCodec.UUID` handles owners. `palettedList` stores repeated values once.
- `encode` and `decode` own their buffers. `decode` rejects trailing bytes. `write` and `read` borrow the caller's buffer.

## Mutations and routes

```java
var graph = paths.server(level);
graph.connectPath(waypoints, waypoint -> Map.of());
graph.setRecord(position.asLong(), signs, record);
var members = graph.records().indexed(signs, districtIndex, districtId);
```

`setRecords(type, replacements)` validates a batch. Null removes a record. Writes update indexes, persistence and replicas. Splits and merges can change component IDs. Use `GraphChange` to invalidate views or `ComponentStates` to track transient state.

- `findPath` defaults to Euclidean A*. Supply `EdgeCost` for weighted or directed routes. Custom heuristics must be admissible.
- `shortestPaths` provides `costTo` and `pathTo` for every reachable node until the next edit. `reconstructComponents` requires symmetric adjacency.
- `graph.adjacency(component)` returns caller-owned arrays. For node `i`, read `neighbors()` from `offsets()[i]` (inclusive) to `offsets()[i + 1]` (exclusive). Entries index `component.nodes()`. Capture both on the owning thread. Edits can reorder indices, so store packed positions for long-lived references.

## Replication and edits

Call `paths.get(level)` on the owning game thread. Workers can call `detached()`, support predicates and index extractors. Keep them independent of world state. `MinecraftNetwork.serverOnly` disables replication.

- `paths.client()` returns immediately. `paths.whenReady()` waits for the first complete snapshot and its listeners, even on empty graphs.
- `paths.deferUntilPublished(action)` queues input behind pending updates. Run it inline if the method returns false.
- `onClientChange` and `revision()` track published changes. Multipart updates publish atomically. Failure requires a fresh snapshot. Level changes cancel waits and invalidate old packets. Recheck nodes after waiting.

Register a `NetworkEdits.Action<T>` with a codec and a server handler that checks permissions and world state. `NetworkEdits.fits(action, dimension, request)` checks the 28 KiB limit including framing. Pass the `submit` UUID to `EditSession.submitted`. Only the matching acknowledgement clears the proposal after publication.

## Effects and walking

Register `NodeEffect` with `paths.registerEffect(effect)`. Send routes with `WalkPathPacket.send(player, paths.id(), positions, driftTranslationKey)` and bind client feedback through `WalkingController.feedback(paths.id(), sink)`. The library handles input, ticks and camera restoration.

## Integration

See [PathNetwork](../../src/main/java/net/rasanovum/viaromana/path/PathNetwork.java), [ChartingService](../../src/main/java/net/rasanovum/viaromana/charting/ChartingService.java) and [ChartingSession](../../src/main/java/net/rasanovum/viaromana/client/data/ChartingSession.java) for the server and client paths.
