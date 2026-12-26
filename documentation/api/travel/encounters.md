# Encounters

Register a unique `EncounterApi.TravelEncounter` with `TravelRegistry.registerEncounter(encounter)` during common initialization. Fade teleport selects at most one stop per trip. No encounters ship by default. [API index](../../api-and-addons.md)

## Selection

| Method | Contract |
| --- | --- |
| `id()` | Stable namespaced ID |
| `chancePer100Blocks(context)` | Finite probability from 0 to 1 per 100 eligible blocks |
| `clearance()` | Finite, nonnegative distance excluded at each end, default 32 blocks |
| `resumeRadius()` | Finite, positive departure radius, default 16 blocks |
| `start(context)` | Create an `ActiveEncounter` after the traveller lands |

`EncounterContext.travel()` holds the original trip. `node()` is an interior route node, which need not have a sign. Keep probability checks free of side effects. Spawn entities in `start`.

Each candidate represents its nearest stretch of eligible route. A constant 10% chance per 100 blocks gives `1 - 0.9^5`, about 41%, over 500 eligible blocks. Definitions run in ID order. The earliest sampled occurrence wins.

## Continuation and cleanup

1. The first landing commits the XP fare and applies traveller's fatigue. The server polls `canContinue()` each tick until it returns true.
2. The player's position at that tick becomes the centre of the departure radius. `continuationMessage()` defaults to `message.via_romana.journey_ready` in the action bar. Return null to stay silent.
3. Leaving the radius triggers a route and access check from the stop. On success, the server calls `close()` and starts a 40-tick fade. Walking back inside cannot reverse it.
4. The server rechecks the route before moving the player. Final arrival reapplies fatigue and completes the original [travel lifecycle](README.md#travel-rules). No second charge, rule validation or encounter roll occurs.

Release encounter resources in `close()`. Death, disconnect, level changes, a replacement journey or server shutdown cancel pending continuation. Encounters do not survive a relog.

[Three-zombie ambush example](../examples/encounter.md)
