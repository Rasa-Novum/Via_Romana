package net.rasanovum.viaromana.path;

import java.util.*;
import net.rasanovum.nexus.NetworkDefinition;
import net.rasanovum.nexus.RecordType;
import net.rasanovum.nexus.minecraft.*;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.addons.builtin.passive.speedboost.NodeProximitySpeedEffect;
import net.rasanovum.viaromana.migration.LegacyPathData;
import net.rasanovum.viaromana.ViaRomanaPermissions;

public final class PathNetwork {
    public static final NetworkDefinition<Node> DEFINITION = new NetworkDefinition<>("via_romana", node -> node.getType().canPathfind());
    public static final RecordType.Index<DestinationMetadata, Long> SIGN = new RecordType.Index<>("sign", true,
            DestinationMetadata::signPos);
    public static final RecordType.Index<DestinationMetadata, UUID> GROUP = new RecordType.Index<>(
            "group",
            false,
            metadata -> metadata.settings().group() == null
                    ? null
                    : metadata.settings().group().id());

    public static final RecordType<DestinationMetadata> DESTINATION = DEFINITION.register(
            new RecordType<>(
                    "via_romana:destination",
                    BufferCodec.nbt(DestinationMetadata::toNbt, DestinationMetadata::fromNbt),
                    true,
                    true,
                    false,
                    SIGN,
                    GROUP),
            node -> true);

    public static final RecordType<UUID> OWNER = DEFINITION
            .register(new RecordType<>("via_romana:owner", BufferCodec.UUID, true, true, true), node -> true);

    public static final MinecraftNetwork<Node, PathGraph> TYPE = new MinecraftNetwork<>(
            RegistryCompat.getLocation("via_romana:paths"), PathGraph::new, Node.CODEC, LegacyPathData::load);

    static {
        // Ordinary players can have PATH_EDIT_ANY without permission to see private destinations.
        TYPE.filterRecords(player -> ViaRomanaPermissions.has(player, ViaRomanaPermissions.GROUP_ADMIN)
                ? null
                : records -> visibleRecords(records, player.getUUID()));
    }

    static Map<RecordType<?>, Object> visibleRecords(Map<RecordType<?>, Object> records, UUID player) {
        if (!(records.get(DESTINATION) instanceof DestinationMetadata metadata)
                || metadata.isAccessibleBy(player))
            return records;
        Map<RecordType<?>, Object> visible = new HashMap<>(records);
        visible.remove(DESTINATION);
        visible.remove(OWNER);
        return visible;
    }

    public static void registerBuiltIns() {
        TYPE.registerEffect(new NodeProximitySpeedEffect());
        TYPE.onServerChange((level, change) -> {
            if (change.topologyChanged()) {
                PathMaps.renderScopes(level, change.updatedScopeIds());
            }
        });
    }

    private PathNetwork() {}
}
