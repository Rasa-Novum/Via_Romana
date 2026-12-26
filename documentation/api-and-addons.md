# Via Romana 3.0.0 addon API

Register shared types during common initialization and UI hooks on the client. Start with [addon setup](creating-addons.md) and [registration, permissions and fallbacks](api/registration.md).

| Task | API |
| --- | --- |
| Add node types, records, edit actions or effects | [PathNetwork](api/graph/README.md) |
| Extend walking charting | [ChartingApi](api/graph/README.md#charting-rules) |
| Define icons, links and sign metadata | [Destination types and events](api/destinations/types.md) |
| Filter or select travel targets | [DestinationApi](api/destinations/discovery.md) |
| Add tooltip data or a picker | [Destination presentation](api/destinations/presentation.md) |
| Manage membership, governance, emblems or territory | [GroupApi](api/group/README.md) |
| Validate trips, move players or collect companions | [TravelApi](api/travel/README.md) |
| Interrupt a fade teleport | [EncounterApi](api/travel/encounters.md) and [ambush example](api/examples/encounter.md) |
| Customize editor pages, charting mode, node colours or edge styles | [Client hooks](api/client/README.md) |

For standalone consumers, see [Nexus](../artifacts/nexus/README.md), [Cartography](../artifacts/cartography/README.md) and [Via Romapa overlays](../artifacts/via-romapa/README.md#client-overlays).
