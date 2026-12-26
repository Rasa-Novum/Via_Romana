package net.rasanovum.viaromana.addons.builtin.pathedit;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.rasanovum.nexus.minecraft.BufferCodec;
import net.rasanovum.nexus.minecraft.NetworkEdits;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.core.LinkHandler;

public final class BuiltInPathEditActions {
    public enum Operation {
        SEVER_NEAREST_NODE,
        REMOVE_BRANCH
    }

    public static final NetworkEdits.Action<Operation> EDIT = new NetworkEdits.Action<>(
            RegistryCompat.getLocation("via_romana:path_edit"),
            new BufferCodec<Operation>(FriendlyByteBuf::writeEnum, buffer -> buffer.readEnum(Operation.class)),
            (player, operation) -> {
                var graph = PathNetwork.TYPE.server((ServerLevel) player.level());
                var nearest = graph.nearest(
                        player.blockPosition().asLong(),
                        ViaRomanaConfig.node_utility_distance,
                        node -> graph.canEditNode(player, node.getPos()));
                if (nearest.isEmpty()) {
                    ViaRomana.LOGGER.warn(
                            "No nearby node found for path edit {} by player {}",
                            operation,
                            player.getName().getString());
                    return false;
                }
                long position = nearest.get().getPos();
                return switch (operation) {
                    case SEVER_NEAREST_NODE -> (graph.getDestination(position).isEmpty()
                            || LinkHandler.canEditDestination(player, graph, position)) && graph.remove(position).changed();
                    case REMOVE_BRANCH ->
                        graph.removeBranch(position, pos -> graph.canEditNode(player, pos)
                                        && graph.getDestination(pos).isEmpty())
                                .changed();
                };
            });

    private BuiltInPathEditActions() {}
}
