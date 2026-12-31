# Destination presentation

The client can calculate the built-in fare locally. Custom providers supply tooltip data on the server. The client chooses a picker and localizes each payload. [API index](../../api-and-addons.md)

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

Register a `DestinationPicker` with `ClientAddonRegistry.registerDestinationPicker(picker)` during client initialization. Local discovery runs immediately when the graph is current. For [server discovery](discovery.md), the client waits for the last response page. Both wait for any pending graph transaction before opening. Both paths call `open(context)` on the highest-priority picker whose `canOpen(context)` succeeds. Ties sort by ID.

[DestinationPickerContext](../../../src/main/java/net/rasanovum/viaromana/api/client/travel/DestinationPickerContext.java) exposes a read-only snapshot of the options, `signPos()` (null for remote access), `sourceNodePos()` and `networkId()`. With debug logging enabled, local sign openings also supply `signTiming()` with a monotonic start time and stage durations in nanoseconds. Otherwise it is null. Each [DestinationOption](../../../src/main/java/net/rasanovum/viaromana/api/travel/DestinationApi.java) has a target node `position()`, `name()`, route `distance()`, `icon()` and `presentationPayloads()`.

```java
import java.util.List;
import net.rasanovum.viaromana.api.client.travel.DestinationPickerContext;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationOption;

private static List<String> labels(DestinationPickerContext context) {
    return context.destinations().stream().map(DestinationOption::name).toList();
}
```

A map picker should wait for `PathNetwork.TYPE.whenReady()` before resolving the scope. A missing scope after synchronization means the request is stale. World changes cancel the wait.
