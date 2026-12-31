# Destination presentation

[API index](../../api-and-addons.md) and [discovery rules](discovery.md)

## Tooltip payloads

Register a server-side `DestinationApi.DestinationPresentationProvider` through `TravelRegistry.registerDestinationPresentationProvider(provider)`. Give it a namespaced `id()` and return payloads from `payloads(DestinationContext context)`.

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

Invalid or oversized payloads are skipped. On the client, call `ClientAddonRegistry.registerDestinationPresentationRenderer(renderer)` with the same ID. `tooltipLines(payload)` returns a `List<Component>`. Unknown IDs add no lines.

Use [filters](discovery.md#filters) for visibility and [travel rules](../travel/README.md#travel-rules) for authorization.

## Pickers

Call `ClientAddonRegistry.registerDestinationPicker(picker)` during client setup. The client waits for pending graph updates and the last response page, if any. Among pickers returning true from `canOpen(context)`, the highest priority wins. ID breaks ties. The winner receives `open(context)`.

[DestinationPickerContext](../../../src/main/java/net/rasanovum/viaromana/api/client/travel/DestinationPickerContext.java) provides `sourceNodePos()`, `networkId()` and `signPos()` (null for remote access).

- `destinations()` holds immutable [options](../../../src/main/java/net/rasanovum/viaromana/api/travel/DestinationApi.java) with `position()`, `name()`, `distance()`, `icon()` and `presentationPayloads()`.
- `signTiming()` supplies nanosecond timings only for local signs with debug logging enabled. Otherwise it returns null.

Map pickers should await `PathNetwork.TYPE.whenReady()` before resolving scope. A missing scope means a stale request. World changes cancel the wait.
