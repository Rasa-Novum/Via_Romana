# Travel

[TravelService](../../../src/main/java/net/rasanovum/viaromana/travel/TravelService.java) handles discovery and travel requests on the server. [API index](../../api-and-addons.md)

## Requests and routes

- `handleDestinationRequest(player, sourceSignPos, autoWalkRequested)` runs [discovery and selection policies](../destinations/discovery.md).
- `requestTravel(player, sourceSignPos, targetPos, autoWalkRequested)` validates the target node and returns `TravelStartResult`. A null source sign requires remote access.

[TravelContext](../../../src/main/java/net/rasanovum/viaromana/api/travel/TravelApi.java) exposes the player, level, graph, source sign, endpoints, network and route. `executor()` is null during selection and available to rules.

`RouteApi.RoutePlan` provides `isEmpty()`, `distance()`, `nodes()` and `positions()`. Use `distance()` for fares and labels to avoid reconstructing the path.

## Executors

Call `TravelRegistry.registerExecutor(executor)` with an `id()`, `canExecute(context)` and `start(context, lifecycle)`. Executors sort by descending `priority()` (default 0), then ID.

| Request | Eligible executor |
| --- | --- |
| `NONE` | Travel disabled |
| `IMMERSIVE` or explicit auto-walk with travel enabled | Only `via_romana:auto_walk_transport` |
| Ordinary `TELEPORT` request | Eligible executors other than auto-walk, including `via_romana:fade_teleport` |

`physicalTravel()` defaults to false. Returning true skips the XP fare and teleport permission check.

| `start` result | Lifecycle |
| --- | --- |
| `TravelStartResult.failed(message)` | Reject before any rule starts |
| `TravelStartResult.completed()` | Start and finish immediately, as auto-walk does at dispatch |
| `TravelStartResult.started()` | Finish later with exactly one `lifecycle.complete()` or `lifecycle.cancel(reason)` |

Async executors must handle interruption, death, disconnect and server stop. Cancellation reasons are `INTERRUPTED`, `PLAYER_DIED`, `PLAYER_DISCONNECTED` and `EXECUTOR_FAILED`. See [TeleportJourneys](../../../src/main/java/net/rasanovum/viaromana/travel/TeleportJourneys.java).

## Travel rules

Register through `TravelRegistry.registerRule(rule)`.

1. `validate(context)` returns `TravelDecision.allow()` or `deny(message)`. The first denial stops travel without cleanup callbacks.
2. Reserve resources in `onStarted(context, result)` after executor acceptance.
3. Only started rules receive `onCompleted(context)` or `onCanceled(context, reason)`. An [encounter](encounters.md) keeps the trip open through final landing.

## XP fare

`TravelCost.quote(context).levels()` returns `max(distance_cost_minimum_levels, ceil(distance * travel_cost / 100))` levels. The fare is zero for creative, spectator, physical travel or a nonpositive rate.

The server recalculates and deducts the fare before `start`. Completion commits payment. For partial travel, call `lifecycle.commitPayment()` at the first landing. Cancellation refunds uncommitted levels to living players.

## Companions

`TravelRegistry.registerCompanionProvider(provider)` adds a synchronous collector. In `collect`, pass same-level companions to `companions.accept(...)` before teleporting. Built-ins collect leashed mobs, pulled carts and linked entities.
