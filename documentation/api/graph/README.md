# Path graph extensions

[PathNetwork](../../../src/main/java/net/rasanovum/viaromana/path/PathNetwork.java) binds the graph to `via_romana:paths`. Use `PathNetwork.TYPE.server(level)`, `.client()` or `.get(level)` on the owning game thread. [API index](../../api-and-addons.md)

## Nodes and records

```java
NodeType station = NodeType.register(RegistryCompat.getLocation("example:station"), false, true);
```

The flags control destination eligibility (`canTeleport`) and traversal (`canPathfind`). A non-traversable node can still be an endpoint. Built-ins are `TELEPORT` and `CHARTING_PREVIEW`.

Register immutable [records](../destinations/types.md#addon-owned-destination-state) on `PathNetwork.DEFINITION`. `graph.setRecord` and `setRecords` maintain indexes and publish changes. `PathNetwork.SIGN` indexes sign positions and `PathNetwork.GROUP` indexes direct membership.

## Charting rules

Call `ChartingApi.register(rule)` on both sides. [Rules](../../../src/main/java/net/rasanovum/viaromana/api/charting/ChartingApi.java) run by descending priority, then ID. The first rejection wins.

| Hook | Contract |
| --- | --- |
| `supportsSurface(level, pos)` | Accept an additional surface. Core edit and reach checks still apply. |
| `preview(level, graph, nodes)` | Inspect the immutable client proposal. Return a rejection `Component` or null. |
| `observe(level, player, nodes)` | Read verified visits and quality at sample 2 and every fifth sample, at most once per second at 20 TPS. |
| `prepare(level, player, graph, nodes)` | Inspect verified server samples without mutating the graph. Return `Decision.allow()`, `Decision.deny(reason)` or `new Decision(null, updates)`. |
| `clearClient()`, `clearPlayer(player)` | Release transient observations on reset or player cleanup. |

`ChartingService.EDIT` commits topology, sign links and `RecordUpdate<?>` batches atomically. Updates can target existing nodes. Supply at most one batch per type across all rules. Sign links reserve `DESTINATION`.

## Edit actions

Pass `new NetworkEdits.Action<>(id, codec, handler)` to `NetworkEdits.register`. The server handler validates permissions and world state before writing, then returns success or failure.

```java
NetworkEdits.submit(BuiltInPathEditActions.EDIT,
        BuiltInPathEditActions.Operation.SEVER_NEAREST_NODE, result -> {});
```

`REMOVE_BRANCH` checks ownership along the branch and stops at linked destinations. See [request limits and acknowledgements](../../../artifacts/nexus/README.md#replication-and-edits).

## Proximity effects

Pass a `NodeEffect<Node>` with `id()` and `radius()` to `PathNetwork.TYPE.registerEffect`. `appliesTo(node)` filters the nearest-node search.

- `onEnter` marks activation. `onTick` tracks the nearest node, player, entity and level.
- `onPlayerExit` fires per rider. `onReset` defaults to `onExit`. Release shared state in `clear()`.
- For one-off lookups use `graph.nearest(packedPos, radius)` or `graph.nearby(packedPos, radius)`.
