# Registration and permissions

Register once during initialization, before opening worlds or screens. Use stable IDs in your mod's namespace for saved data and packets. [API index](../api-and-addons.md)

## Common initialization

| Extension | Registration | Duplicate ID |
| --- | --- | --- |
| Node, link and icon types | `NodeType`, `DestinationLinkType`, `DestinationIcon` | Keep first |
| Node records and effects | `PathNetwork.DEFINITION.register`, `PathNetwork.TYPE.registerEffect` | Reject |
| Graph edits | `NetworkEdits.register` | Reject |
| Charting rules | `ChartingApi.register` | Reject |
| Group providers and emblem extractors | `GroupApi`, `GroupEmblem.registerItemExtractor` | Reject |
| Encounters | `TravelRegistry.registerEncounter` | Reject |
| Executors and presentation providers | `TravelRegistry` | Replace with warning |

`TravelRegistry` appends rules, filters, selection policies and companion providers in registration order. Registering one twice runs it twice. `GroupEvents` and `DestinationEvents` also append listeners.

## Client initialization

Register after Via Romana installs its defaults. `ClientAddonRegistry` replaces pickers and presentation renderers by ID, node colours by type and the active charting mode globally. `GroupEmblemClientApi` replaces renderers by emblem type. `LinkEditorApi` and `MapStyleApi` reject duplicate IDs.

## Persistence and packets

Register shared types on both sides. Unknown node and link keys resolve to `TELEPORT` and `NONE`. Missing [datapack icons](destinations/types.md#destination-icons) retain their keys and show the signpost until assets arrive. Other unknown icons resolve to `SIGNPOST`.

Unknown record columns are skipped on decode. Supply defaults for missing addon data. See [graph codecs](../../artifacts/nexus/README.md#register-a-graph) and [packet registration](../architecture.md#startup-and-packets).

## Permissions

[ViaRomanaPermissions](../../src/main/java/net/rasanovum/viaromana/ViaRomanaPermissions.java) registers Rosetta permission nodes with vanilla operator levels as defaults. The first seven sync to clients. The server checks the current player's permissions directly.

| Node | Level | Scope |
| --- | ---: | --- |
| `via_romana.charting` | 0 | Chart paths |
| `via_romana.path.edit` | 0 | Edit owned or unowned nodes and perform open group actions |
| `via_romana.path.edit_any` | 0 | Edit other players' nodes with `path.edit` |
| `via_romana.link` | 0 | Link destinations |
| `via_romana.teleport` | 0 | Use nonphysical travel in `TELEPORT` mode |
| `via_romana.group.create_root` | 0 | Create or promote root groups with `path.edit` |
| `via_romana.group.admin` | 2 | Steward groups and see private destination records |
| `via_romana.command.paths` | 2 | Clear or claim paths |
| `via_romana.command.map` | 2 | Refresh terrain or biomes |
| `via_romana.command.config` | 2 | Reload configuration |

Anyone can open the groups ledger. [Group governance](group/README.md#governance) controls changes. See [ViaRomanaConfig](../../src/main/java/net/rasanovum/viaromana/ViaRomanaConfig.java) for synchronized `@ServerSetting` values.
