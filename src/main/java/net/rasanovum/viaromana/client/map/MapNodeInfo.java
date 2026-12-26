package net.rasanovum.viaromana.client.map;

import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record MapNodeInfo(
        List<BlockPos> connections,
        Set<BlockPos> dashedConnections) {
    public MapNodeInfo {
        connections = List.copyOf(connections);
        dashedConnections = Set.copyOf(dashedConnections);
    }
}
