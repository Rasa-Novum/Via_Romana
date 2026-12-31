# Destination discovery and selection

[DestinationApi](../../../src/main/java/net/rasanovum/viaromana/api/travel/DestinationApi.java) exposes server-side filters and selection policies. [API index](../../api-and-addons.md)

Ordinary signs use the synced client graph. The server handles direct warps, remote requests and signs opened before sync. Registering a custom filter, selection policy, presentation provider or executor also moves discovery to the server.

## Eligibility

Start at a reachable linked sign. Remote access uses the nearest node in range and requires a charting map in hand. Targets must be distinct, reachable, teleportable and accessible within the same physical network.

The server rechecks every selection and removes stale sign links in loaded chunks. `DestinationContext` exposes the player, level, graph, source and target nodes, network, sign `metadata()` and [route()](../travel/README.md#requests-and-routes). Listings share one shortest-path search.

## Filters

Register side-effect-free filters during common setup.

```java
TravelRegistry.registerDestinationFilter(context ->
        hasVisited(context.player(), context.destinationNode()));
```

Returning false hides the target and denies direct requests. Filters can repeat at departure and after encounters. Reserve resources in [travel rules](../travel/README.md#travel-rules).

## Selection policies

`TravelRegistry.registerDestinationSelectionPolicy(policy)` adds a shortcut before the [picker](presentation.md#pickers). When travel is enabled, `selectDestination(context)` runs in registration order. For an entry in `context.destinations()`, return `Optional.of(entry.destinationNode())` to select it or `Optional.empty()` to defer.

The first selection triggers a fresh travel check. `DirectTargetSelectionPolicy` selects an eligible configured target.
