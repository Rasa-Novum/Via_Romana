# Client extensions

Register client hooks after Via Romana's defaults. [API index](../../api-and-addons.md)

## Charting mode

`ClientAddonRegistry.setChartingMode(mode)` sets the active `ChartingMode`. Implement `id()`, `start`, `tick`, `finish` and `cancel`. Each lifecycle method receives `ClientLevel` and `LocalPlayer`. `cancel` also receives `showMessage`. `canStart` defaults to true.

Walking requires the default `ChartingSample(pos, quality)` types, `CHARTING_PREVIEW` and `TELEPORT`. The server measures quality per visit. See [charting rules](../graph/README.md#charting-rules).

## Sign editor pages

`LinkEditorApi.register(page)` adds a bookmark. Supply a namespaced `id()`, 32x32 `texture()`, `tooltip()` and `open(context)`. Pages sort by ascending `order()` (default 100), then ID.

- `visible(context)` controls availability. `initialize(context)` runs at setup.
- `context.sign()`, `node()` and `settings()` expose positions and the draft. `useDefaultIcon(icon)` preserves explicit choices.
- Return to `context.parent()` to keep the draft open.

## Edge styles and node colours

`MapStyleApi.register(provider)` classifies edges on the client thread. `dashed(graph, a, b)` receives packed endpoints in ascending order. Return true for dashed, false for solid or null to defer. Higher priorities run first, then ID. Solid is the fallback.

Record edits can rerun providers for every cached edge in the affected network. Only the result reaches the worker.

`ClientAddonRegistry.registerNodeColor(type, 0x33AAFF)` sets node RGB. Unknown types inherit the teleport colour, then white.

## Group emblems

```java
GroupEmblemClientApi.register(type, emblem ->
        new GroupEmblemClientApi.ResolvedTexture(texture, 32, 16));
```

Return null for the default texture. `resolve(emblem).fitWithin(maxSize, minSide)` preserves aspect ratio until the shorter side reaches its minimum. See [emblem extraction](../group/README.md#emblems) and [destination pickers](../destinations/presentation.md).
