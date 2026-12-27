# Nexus

A level-scoped graph with typed records, routes and optional client replication. Via Romana bundles the matching target and Rosetta.

`net.rasanovum.nexus:nexus-<target>:0.1.0` · `https://raw.githubusercontent.com/Rasa-Novum/Via_Romana/maven/` · `publishNexusMavenArtifacts` / `:nexus:<target>:publishToMavenLocal`

## Register a graph

Register on both sides during common initialization. Extend `NetworkNode` with immutable sample data. `detached()` must return a fresh copy without edges. Supply a `BufferCodec<List<Waypoint>>` for the samples. The graph serializes connections and records separately.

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

The three record flags select persistence, replication and value palettes. Keep IDs and codecs stable. Index keys must be immutable, and extractors must be pure. Null keys contribute no membership. `NetworkCodec` skips unknown record columns and discards their payloads.

- `BufferCodec.nbt(toNbt, fromNbt)` requires a non-null compound. The disk variant uses Rosetta `NbtStreams`. Use `BufferCodec.UUID` for owner records.
- `BufferCodec.palettedList` writes repeated values once, then an index and the remaining fields for each item. The palette codec resolves unknown keys.
- `encode` and `decode` own their buffers. `decode` rejects trailing bytes. `write` and `read` leave the caller's buffer open.

## Mutations and routes

```java
var graph = paths.server(level);
graph.connectPath(waypoints, waypoint -> Map.of());
graph.setRecord(position.asLong(), signs, record);
var members = graph.records().indexed(signs, districtIndex, districtId);
```

Use `setRecords(type, replacements)` for one validated batch. A null value removes a record. Writes update indexes, persistence and replication automatically. Merges and splits can change component IDs, so invalidate derived views using `GraphChange`.

- `findPath` uses Euclidean A* by default. Supply `EdgeCost` for directed or weighted routes. A custom heuristic must be admissible.
- `shortestPaths` shares `costTo` and `pathTo` results until the graph changes. `reconstructComponents` requires symmetric adjacency.
- `ComponentStates` tracks transient state across component changes without saving or syncing it. `MinecraftNetwork.serverOnly` disables replication for a persistent graph.

## Replication and edits

Access `paths.get(level)` on the owning game thread. Only detached snapshots with immutable values can cross to workers.

1. `paths.client()` returns immediately. Use `paths.whenReady()` on the client thread to wait for the first complete snapshot and its listeners. An empty graph counts as ready.
2. A level change cancels pending waits and starts a new session. The replica ignores old packets, including on return to the same dimension. Recheck node existence after waiting.
3. Use `paths.onClientChange(...)` and `paths.revision()` to invalidate caches. A multipart batch stays private until every part validates.

Register a `NetworkEdits.Action<T>` with a codec and a server handler that checks permissions and world state. `NetworkEdits.fits(action, dimension, request)` checks the 28 KiB limit including framing. Pass the UUID from `submit` to `EditSession.submitted`. Only the matching acknowledgement may clear the proposal, after authoritative updates arrive.

## Effects and walking

Register `NodeEffect` with `paths.registerEffect(effect)`. Send routes with `WalkPathPacket.send(player, paths.id(), positions, driftTranslationKey)` and bind client feedback through `WalkingController.feedback(paths.id(), sink)`. The library handles input, ticks and camera restoration.

## Integration

See [PathNetwork](../../src/main/java/net/rasanovum/viaromana/path/PathNetwork.java), [ChartingService](../../src/main/java/net/rasanovum/viaromana/charting/ChartingService.java) and [ChartingSession](../../src/main/java/net/rasanovum/viaromana/client/data/ChartingSession.java) for the server and client paths.
