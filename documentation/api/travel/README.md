# Travel

[TravelService](../../../src/main/java/net/rasanovum/viaromana/travel/TravelService.java) authorizes the destination, selects an executor, validates rules and reserves the fare before starting a trip. [API index](../../api-and-addons.md)

## Requests and routes

- `TravelService.handleDestinationRequest(player, sourceSignPos, autoWalkRequested)` handles server-side discovery and applies a [selection policy](../destinations/discovery.md#selection-policies).
- `TravelService.requestTravel(player, sourceSignPos, targetPos, autoWalkRequested)` validates a selection from either picker path and returns `TravelStartResult`. Pass the target node position. A null source sign requires remote map access.

[TravelApi.TravelContext](../../../src/main/java/net/rasanovum/viaromana/api/travel/TravelApi.java) exposes the player, level, graph, nullable source sign position, source and target nodes, network, route and executor. `executor()` is null during selection and available to rules.

`RouteApi.RoutePlan` provides `isEmpty()`, `distance()`, `nodes()` and `positions()`. Use distance for fares and labels so listings can defer reconstructing the path.

## Executors

Register a `TravelExecutor` through `TravelRegistry.registerExecutor(executor)`. Supply `id()`, `canExecute(context)` and `start(context, lifecycle)`. Higher `priority()` runs first (default 0), then ID.

| Request | Eligible executor |
| --- | --- |
| `NONE` | Travel disabled |
| `IMMERSIVE` or explicit auto-walk with travel enabled | Only `via_romana:auto_walk_transport` |
| Ordinary `TELEPORT` request | Eligible executors other than auto-walk, including `via_romana:fade_teleport` |

`physicalTravel()` defaults to false. Physical executors skip the core XP fare and teleport permission check. Returning true does not put an executor in the auto-walk slot.

| `start` result | Lifecycle |
| --- | --- |
| `TravelStartResult.failed(message)` | Reject before any rule starts |
| `TravelStartResult.completed()` | Start and finish immediately, as auto-walk does at dispatch |
| `TravelStartResult.started()` | Finish later with exactly one `lifecycle.complete()` or `lifecycle.cancel(reason)` |

Async executors must clean up on interruption, death, disconnect and server stop. Cancellation reasons are `INTERRUPTED`, `PLAYER_DIED`, `PLAYER_DISCONNECTED` and `EXECUTOR_FAILED`. See [TeleportJourneys](../../../src/main/java/net/rasanovum/viaromana/travel/TeleportJourneys.java) for fade timing and cleanup.

## Travel rules

Register a `TravelRule` with `TravelRegistry.registerRule(rule)`.

1. `validate(context)` returns `TravelDecision.allow()` or `deny(message)`. The first denial stops the trip. Avoid reserving resources here because a later check can fail before any cleanup callback.
2. `onStarted(context, result)` runs after the executor accepts the trip. Reserve addon resources here.
3. Only rules whose start callback ran receive `onCompleted(context)` or `onCanceled(context, reason)`. An [encounter](encounters.md) keeps the original lifecycle open through the final landing.

## XP fare

`TravelCost.quote(context)` charges `max(distance_cost_minimum_levels, ceil(distance * travel_cost / 100))` levels. A nonpositive rate disables the fare. Creative, spectator and physical travel are free. The server recalculates the quote on request.

The server deducts levels before calling `start`. Call `lifecycle.commitPayment()` after partial travel, as fade teleport does at its first successful landing. Completion also commits the fare. Cancellation refunds uncommitted levels only while the player is alive.

## Companions

`TravelRegistry.registerCompanionProvider(provider)` adds a synchronous `CompanionProvider`. In `collect`, pass same-level companions to `companions.accept(...)` before teleport movement starts. Built-ins collect leashed mobs, pulled carts and linked entities.
