# Destination types and data

Register icons and link types on both sides. Saves and packets refer to stable namespaced keys. [API index](../../api-and-addons.md)

## Destination icons

```java
DestinationIcon icon = DestinationIcon.register(
        RegistryCompat.getLocation("example:harbour"),
        RegistryCompat.getLocation("example:textures/screens/marker_harbour.png"));
```

`DestinationIcon.byKey(key)` looks up a marker. `values()` includes the built-in `via_romana` icons `signpost`, `house`, `shop`, `tower`, `cave`, `crop`, `portal` and `book`.

Put datapack PNGs in `data/via_romana/destination_icons/`. For example, `harbour.png` becomes `via_romana:destination_icons/harbour.png`. `SyncedPngChannel` sends the assets. Until a texture arrives, the client keeps its key and draws the signpost.

## Destination link types

```java
DestinationLinkType ferry = DestinationLinkType.register(
        RegistryCompat.getLocation("example:ferry"), "ferry",
        true, true, false, (metadata, playerId) -> true);
```

After the key and translation suffix, the flags control editor visibility, target eligibility and automatic owner assignment. The final `AccessRule` checks metadata against the player's UUID. Supply `gui.viaromana.<suffix>_button` and `gui.viaromana.<suffix>_tooltip` translations.

| Built-in key | Editor | Target |
| --- | --- | --- |
| `via_romana:none` | Hidden | No |
| `via_romana:access` | Selectable | No |
| `via_romana:destination` | Selectable | Public |
| `via_romana:private` | Selectable | Owner only |

## Destination data

`LinkRequest(signPos, nodePos, settings)` carries the same proposal for standalone edits and chart submissions. The server validates the sign, node and permissions, sanitizes the name and derives private ownership from the player.

```java
var settings = new DestinationSettings(
        DestinationLinkType.DESTINATION, "Harbour", DestinationIcon.SIGNPOST, null, null);
var request = new LinkRequest(signPos, nodePos, settings);
```

`DestinationSettings` saves `linkType`, `name`, `icon`, optional `group` UUID and fallback `groupName`, and optional `directTarget` as a packed block position. `DestinationMetadata` adds the packed sign position and nullable private owner. The graph stores it under `PathNetwork.DESTINATION` at the node position.

Use [GroupApi.assignDestination](../group/README.md#mutations) to update the `GroupRef`. `PathNetwork.GROUP` indexes its UUID.

### Addon-owned destination state

Register immutable values on `PathNetwork.DEFINITION` with an addon codec. This visitor set persists server-side without replication or a value palette.

```java
RecordType<Set<UUID>> visitors = PathNetwork.DEFINITION.register(
        new RecordType<>("example:visitors", visitorCodec, true, false, false),
        node -> true);
```

Call `graph.setRecord(nodePos, visitors, Set.copyOf(updatedSet))` on the server thread. Read through `graph.records().get(nodePos, visitors)`. Sign edits and unlinking preserve addon records. Deleting the node removes them.

For a visit requirement, record actual proximity with a [node effect](../graph/README.md#proximity-effects) and enforce it with a [filter](discovery.md#filters). Auto-walk completes at dispatch, before the traveller arrives.

## Destination events

`DestinationEvents.register(listener)` receives sign changes after successful linking, unlinking or destruction. `Change` includes the server level, nullable player, packed node position and previous and current metadata. A null current value means removal.

Use this hook to clear data tied to a specific sign. For direct graph edits, listen to `PathNetwork.TYPE.onServerChange`. Client-editable addon data needs its own validated [edit action](../graph/README.md#edit-actions).
