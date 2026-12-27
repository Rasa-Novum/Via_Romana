# Via Romana 3.0.2 Changelog

### Fixes
- **Forge 3.0.x Launch Crash:** Fixed Forge releases publishing the unobfuscated dev jar instead of the reobfuscated jar (oops).
- **NeoForge 26.1.2 Support:** Switched `26.1-neoforge` from early `26.1.0-beta` to stable NeoForge `26.1.2` (`26.1.2.71+`, built on `26.1.2.130`).
- **Auto-Walk Spinning:** Fixed camera half-spins past off-center road nodes.
- **Dimension-Change Sync Recovery:** Added retry recovery for unacknowledged terrain manifests and pending client graph syncs so signs/charting recover automatically after portal transitions without relogging.
- **Server Log Spam:** Downgraded routine Cartography map preparation and streaming telemetry logs from `INFO` to `DEBUG` and stripped the unused Fabric refmap entry from `cartography.mixins.json`.

### Improvements
- **Destination Sign Editor:** Changes now save automatically as you edit and when closing or switching sign tabs.
