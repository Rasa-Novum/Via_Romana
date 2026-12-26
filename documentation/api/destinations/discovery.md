# Destination discovery and selection

[DestinationApi](../../../src/main/java/net/rasanovum/viaromana/api/travel/DestinationApi.java) exposes server-side filters and selection policies. [API index](../../api-and-addons.md)

## Eligibility

`TravelService` starts from a reachable linked sign or, with remote access enabled and a charting map in hand, the nearest node in range. A target must be another node in the same physical component with a valid route, a teleportable node type and an accessible target link.

`DestinationContext` supplies `player()`, `level()`, `graph()`, `sourceNode()`, `destinationNode()`, `network()` and `route()`. Listings share a shortest-path search. Reading `route().distance()` avoids reconstructing the node list. A travel request resolves its own path.

## Filters

Register a side-effect-free `DestinationFilter` during common initialization. For example, require an addon-owned visit record.

```java
TravelRegistry.registerDestinationFilter(context ->
        hasVisited(context.player(), context.destinationNode()));
```

Implement `hasVisited` in the addon. Returning false hides the option and denies direct requests. Filters can run again at departure and after an encounter. Reserve resources through [travel rules](../travel/README.md#travel-rules).

## Selection policies

`TravelRegistry.registerDestinationSelectionPolicy(policy)` adds a shortcut before the picker opens. `selectDestination(DestinationRequestContext)` receives the player, level, graph, nullable source sign, source node, network and eligible `destinations()`.

When travel is allowed, policies run in registration order. Return `Optional.empty()` to defer. The first selected `Node` triggers a fresh travel check. The built-in `DirectTargetSelectionPolicy` selects a configured target only if it appears in the eligible list.

Otherwise the server sends [destination options](presentation.md) to the client.
