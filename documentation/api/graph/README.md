# Path graph extensions

[PathNetwork](../../../src/main/java/net/rasanovum/viaromana/path/PathNetwork.java) binds the graph to `via_romana:paths`. Use `PathNetwork.TYPE.server(level)`, `.client()` or `.get(level)` on the owning game thread. [API index](../../api-and-addons.md)

## Nodes and records

```java
NodeType station = NodeType.register(RegistryCompat.getLocation("example:station"), false, true);
```

`canTeleport` controls destination eligibility. `canPathfind` allows routes through the node. A blocked intermediate node can still be an endpoint. The built-ins are `TELEPORT` and `CHARTING_PREVIEW`.

Attach immutable [typed records](../destinations/types.md#addon-owned-destination-state) through `PathNetwork.DEFINITION`. Write with `graph.setRecord` or `setRecords` to maintain indexes and publish changes. `PathNetwork.SIGN` looks up one destination by sign position. `PathNetwork.GROUP` indexes direct group membership.

## Charting rules

Register a [ChartingApi.Rule](../../../src/main/java/net/rasanovum/viaromana/api/charting/ChartingApi.java) on both sides with `ChartingApi.register(rule)`. Higher priorities run first, then ID. The first rejection wins.

| Hook | Contract |
| --- | --- |
| `supportsSurface(level, pos)` | Accept an additional surface. Core edit and reach checks still apply. |
| `preview(level, graph, nodes)` | Inspect the immutable client proposal. Return a rejection `Component` or null. |
| `observe(level, player, nodes)` | Inspect the full immutable preview built from server-verified visits and their measured quality. Runs at sample 2 and every fifth sample, at most once per second at 20 TPS. |
| `prepare(level, player, graph, nodes)` | Inspect verified server samples without mutating the graph. Return `Decision.allow()`, `Decision.deny(reason)` or `new Decision(null, updates)`. |
| `clearClient()`, `clearPlayer(player)` | Release transient observations on reset or player cleanup. |

`ChartingService.EDIT` combines the prepared `RecordUpdate<?>` batches and validated sign links with the topology in one `connectPath` call. Supply at most one batch per record type across all rules. Sign links already supply the `DESTINATION` batch. Updates may target existing nodes. Validation failures roll back the edit.

## Edit actions

Register `new NetworkEdits.Action<>(id, codec, handler)` through `NetworkEdits.register`. The server handler must validate the player's permissions and world state before writing. Its boolean result acknowledges the request.

```java
NetworkEdits.submit(BuiltInPathEditActions.EDIT,
        BuiltInPathEditActions.Operation.SEVER_NEAREST_NODE, result -> {});
```

`REMOVE_BRANCH` checks ownership along the branch and stops at linked destinations. See [request limits and acknowledgements](../../../artifacts/nexus/README.md#replication-and-edits).

## Proximity effects

Register `NodeEffect<Node>` through `PathNetwork.TYPE.registerEffect(effect)`. Supply `id()` and `radius()`. Override `appliesTo(node)` to restrict the nearest-node search.

- `onEnter` fires on activation. Use `onTick` to follow changes in the nearest node. Its context includes the player, affected entity, level and node.
- `onPlayerExit` runs for each departing rider, even when another rider remains. `onReset` defaults to `onExit`. Release shared state in `clear()`.
- For a one-off lookup, call `graph.nearest(packedPos, radius)` or `graph.nearby(packedPos, radius)`.
