# Client extensions

Register these hooks in the client initializer after Via Romana installs its defaults. [API index](../../api-and-addons.md)

## Charting mode

`ClientAddonRegistry.setChartingMode(mode)` replaces the single active `ChartingMode`. Supply `id()`, `start`, `tick`, `finish` and `cancel`. Each lifecycle method receives `ClientLevel` and `LocalPlayer`. `cancel` also receives `showMessage`. `canStart` defaults to true.

`ChartingSample(pos, quality)` previews `CHARTING_PREVIEW` and proposes `TELEPORT` on commit. The four-argument constructor accepts custom types, but the walking protocol requires those two defaults. The server uses quality recorded at each visit. Use [charting rules](../graph/README.md#charting-rules) to extend ordinary walking.

## Sign editor pages

`LinkEditorApi.register(page)` adds a bookmark alongside group and direct-warp pages. Provide a namespaced `id()`, 32x32 `texture()`, `tooltip()` and `open(context)`. Pages sort by ascending `order()` (default 100), then ID.

- `visible(context)` controls availability. `initialize(context)` runs during editor setup.
- `context.sign()`, `node()` and `settings()` expose the positions and unsaved draft. `useDefaultIcon(icon)` preserves explicit icon choices.
- Return to `context.parent()` to keep the draft open without submitting a link.

## Edge styles and node colours

`MapStyleApi.register(provider)` adds a client-thread edge classifier. `dashed(graph, a, b)` receives packed endpoints in ascending order. Return true for dashes, false for solid or null to defer. Higher priority runs first, then ID. The fallback is solid. Providers can read the live graph, so a record edit can rerun them for every edge in the affected cached network. Keep this callback inexpensive.

Read graph records during capture. Only the result reaches the map worker. For node RGB, call `ClientAddonRegistry.registerNodeColor(type, 0x33AAFF)`. Unknown types inherit the teleport colour, then white.

## Group emblems

```java
GroupEmblemClientApi.register(type, emblem ->
        new GroupEmblemClientApi.ResolvedTexture(texture, 32, 16));
```

Return null for the default texture. `resolve(emblem).fitWithin(maxSize, minSide)` preserves aspect ratio until the shorter side reaches its minimum. See [emblem extraction](../group/README.md#emblems) and [destination pickers](../destinations/presentation.md).
