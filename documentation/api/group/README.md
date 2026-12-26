# Destination groups

[GroupApi](../../../src/main/java/net/rasanovum/viaromana/api/group/GroupApi.java) manages up to 4,096 groups per dimension in a hierarchy at most eight levels deep. Membership is independent of road connectivity. [API index](../../api-and-addons.md)

## Queries

Queries accept a client or server `Level`. Pass packed longs for node positions.

| Query | Methods |
| --- | --- |
| Identity | `get(level, id)`, `byExternal(level, ref)`, `all(level)` |
| Hierarchy | `roots`, `children`, `lineage`, `ancestors`, `descendants`, `isDescendantOf` |
| Membership | `groupOf(level, nodePos)`, `lineageOf(level, nodePos)`, `isMemberOf(level, nodePos, groupId)` |
| Destinations | `destinationsIn(level, groupId, includeDescendants)` |
| Territory | `findContaining(level, blockX, blockZ)` |

`lineage` includes the group, ordered from the root. `ancestors` starts at the parent. `isMemberOf` includes descendants.

## Mutations

Run writes on the server thread. **Direct calls trust the caller.** Check `GroupPermissions` before applying player requests. An optional `ServerPlayer` actor on hierarchy mutations identifies the event source.

```java
Group city = GroupApi.upsert(level, Group.draft("Harbour")
        .external(RegistryCompat.getLocation("example:towns"), "harbour")
        .color(0x336688));
GroupApi.assignDestination(level, nodePos.asLong(), city.id());
GroupApi.update(level, city.id(), draft -> draft.color(null));
```

| Method | Effect |
| --- | --- |
| `create(level, draft)` | Create a named group with a supplied or generated UUID |
| `upsert(level, draft)` | Match by UUID, then external reference, otherwise create |
| `ensureHierarchy(level, drafts)` | Upsert in order, parenting each later entry to its predecessor |
| `update(level, id, edit)` | Apply a draft patch and return `Optional<Group>` |
| `reparent(level, id, parentId)` | Move a group, passing null for a root |
| `dissolve(level, id)` | Promote children and destinations to the parent, ungrouping destinations at the root |
| `assignDestination(level, nodePos, groupId)` | Change a linked node's group or clear it with null |

`Group.draft(name)` starts a new group. `Group.draft()` starts an empty patch. Omitted fields survive updates. An explicit null clears nullable values or resets the emblem and governance to their defaults. Use a UUID when clearing an external reference.

Draft fields are `id`, `parent`, `name` (64 characters), `emblem`, `owner`, `governance`, `capital`, `external`, `territory` and `color`. `Group.ExternalRef` pairs a provider ID with a key of up to 128 characters.

## Governance

Open actions require `via_romana.path.edit`. Stewards include the owner, ancestor owners and players with `via_romana.group.admin`. Root creation and promotion require both path editing and `via_romana.group.create_root`.

| Governance | Attach destinations or add children | Modify or dissolve |
| --- | --- | --- |
| `OPEN` (new groups) | Open | Open |
| `PROTECTED` | Open | Stewards |
| `CLOSED` | Stewards | Stewards |

Unknown governance keys load as `CLOSED`. Moving checks the group, detachment from the old parent and admission to the new one. Register providers during common initialization. Both use descending priority, then ID. Permission actions are `CREATE_ROOT`, `CREATE_CHILD`, `ATTACH_DESTINATION`, `EDIT`, `MOVE`, `DETACH_CHILD` and `DISSOLVE`.

- `GroupApi.registerPermissionProvider(provider)` calls `check(level, player, action, target, newParent)`. Either group may be null. Return `PermissionDecision.pass()`, `allow()` or `deny(reason)`. The first non-pass decision overrides default governance.
- `GroupApi.registerAssignmentProvider(provider)` calls `resolve(level, player, signPos, nodePos)`. The player may be null. The first `Assignment.enforce(id)` wins over any `suggest(id)`. Return `none()` to defer. Sign linking applies enforced assignments subject to permissions. Suggestions remain advisory.

## Emblems

Use `GroupEmblem.defaultEmblem()`, `icon(key)` or `banner(baseColor, layers)` with up to 16 banner layers. Put datapack PNGs under `data/via_romana/group_emblems/`. A custom `new GroupEmblem(type, data)` must fit in 8 KiB encoded.

`GroupEmblem.registerItemExtractor(id, priority, extractor)` takes an `ItemStack` to `Optional<GroupEmblem>`. The first present result wins. For a new custom emblem submitted by a player, the server must reproduce it from their inventory. Pair it with a [client renderer](../client/README.md#group-emblems).

## Territory

`GroupTerritory(color, polygons)` accepts up to 32 polygons with 3 to 512 `Point2D(x, z)` vertices each. `findContaining` prefers the deepest matching group, then the smallest bounding area. Borders grant no permissions.

`resolveColor()` chooses the RGB override, nonempty territory colour, banner base colour or `Group.DEFAULT_COLOR`, in that order.

## Events

`GroupEvents.register(listener)` receives `CREATED`, `UPDATED`, `REPARENTED` and `DISSOLVED` after publication. Each change includes the level, nullable actor, action and previous and current groups. For sign changes, use [DestinationEvents](../destinations/types.md#destination-events).
