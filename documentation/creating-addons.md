# Creating an addon

Compile and run against Via Romana 3.0.0 for the same Minecraft version and loader. Include the matching Nexus and Rosetta artifacts on the compile classpath if you import their classes directly.

## Loader metadata

Declare `via_romana` as a required dependency. Replace `yourmod` with your mod ID.

### Fabric (`fabric.mod.json`)

```json
{
  "depends": {
    "via_romana": ">=3.0.0"
  }
}
```

### Forge (`mods.toml`)

```toml
[[dependencies.yourmod]]
modId = "via_romana"
versionRange = "[3.0.0,)"
mandatory = true
ordering = "AFTER"
side = "BOTH"
```

### NeoForge (`neoforge.mods.toml`)

```toml
[[dependencies.yourmod]]
modId = "via_romana"
versionRange = "[3.0.0,)"
type = "required"
ordering = "AFTER"
side = "BOTH"
```

## Limiting long trips

This rule rejects routes over 1,000 blocks unless the executor moves the player physically. Register it once in your common initializer. Add `message.example.route_too_long` to your language files.

```java
TravelRegistry.registerRule(new TravelApi.TravelRule() {
    @Override
    public TravelApi.TravelDecision validate(TravelApi.TravelContext context) {
        if (context.executor().physicalTravel() || context.route().distance() <= 1000) {
            return TravelApi.TravelDecision.allow();
        }
        return TravelApi.TravelDecision.deny(Component.translatable("message.example.route_too_long"));
    }
});
```

The server selects an executor before it validates rules. A denied trip can still appear in the picker. To hide it during discovery too, use a [destination filter](api/destinations/discovery.md) for conditions independent of the executor.

## Where to register

- Common initialization handles [shared records and keys](api/registration.md), [travel rules](api/travel/README.md) and [encounters](api/examples/encounter.md).
- Client initialization handles [pickers and tooltips](api/destinations/presentation.md), [sign pages and map styles](api/client/README.md). Keep screen classes out of common entrypoints.
- Find built-in examples in [addons/builtin](../src/main/java/net/rasanovum/viaromana/addons/builtin) and the [XP fare implementation](../src/main/java/net/rasanovum/viaromana/travel/cost).

[API index](api-and-addons.md)
