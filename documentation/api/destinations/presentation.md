# Destination presentation

The server supplies tooltip data. The client chooses a picker and localizes each payload. [API index](../../api-and-addons.md)

## Tooltip payloads

Register a `DestinationApi.DestinationPresentationProvider` with `TravelRegistry.registerDestinationPresentationProvider(provider)`. Give it a namespaced `id()` and implement `payloads(DestinationContext context)`.

```java
CompoundTag data = new CompoundTag();
data.putInt("toll", toll);
return List.of(new DestinationApi.DestinationPresentationPayload(id(), data));
```

`DestinationResponseS2C` counts encoded provider IDs and NBT against these limits.

| Limit | Maximum |
| --- | ---: |
| Destinations per response | 65,536 |
| Payloads per destination | 8 |
| Bytes per payload | 8 KiB |
| Presentation data across all pages | 8 MiB |

Invalid or oversized payloads are skipped. Register a `DestinationPresentationRenderer` with the same ID through `ClientAddonRegistry.registerDestinationPresentationRenderer(renderer)`. Return a `List<Component>` from `tooltipLines(payload)`. Unknown renderers contribute no lines.

Tooltip text cannot prevent selection. Use a [destination filter](discovery.md#filters) to hide an option or a [travel rule](../travel/README.md#travel-rules) to deny a trip.

## Pickers

Register a `DestinationPicker` with `ClientAddonRegistry.registerDestinationPicker(picker)`. After the last page arrives, the client calls `open(context)` on the highest-priority picker whose `canOpen(context)` succeeds. Ties sort by ID.

- `DestinationPickerContext` exposes `destinations()`, `signPos()`, `sourceNodePos()` and `networkId()`.
- Each `DestinationOption` exposes `position()`, `name()`, `distance()`, `icon()` and `presentationPayloads()`.
- A list picker can open immediately. A map picker should wait for `PathNetwork.TYPE.whenReady()` before resolving the scope. A missing scope after synchronization means the request is stale. World changes cancel the wait.
