package net.rasanovum.viaromana.network.packets;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.nexus.minecraft.NetworkCodec;
import net.rasanovum.nexus.minecraft.NetworkEdits;
import net.rasanovum.viaromana.api.charting.ChartingApi;
import net.rasanovum.viaromana.network.ServerRequestValidator;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.PathMaps;

public record PreProcessChunksC2S(List<NodeData> tempNodes) implements RosettaPacket {
    public PreProcessChunksC2S(List<NodeData> tempNodes) {
        this.tempNodes = tempNodes != null ? List.copyOf(tempNodes) : List.of();
    }

    public PreProcessChunksC2S(FriendlyByteBuf buf) {
        this(readNodes(buf));
    }

    private static List<NodeData> readNodes(FriendlyByteBuf buf) {
        NetworkCodec.bounded(buf.readableBytes(), NetworkEdits.MAX_REQUEST_BYTES);
        return NodeData.CODEC.read(buf);
    }

    public void write(FriendlyByteBuf buf) {
        int start = buf.writerIndex();
        NodeData.CODEC.write(buf, tempNodes);
        NetworkCodec.bounded(buf.writerIndex() - start, NetworkEdits.MAX_REQUEST_BYTES);
    }

    public void handle(ServerLevel level, ServerPlayer player) {
        if (ServerRequestValidator.chartNodesRejectionReason(player, tempNodes, true) != null) return;
        ChartingApi.observe(level, player, tempNodes);
        Set<Long> nodeLongs = tempNodes.stream().map(node -> node.pos().asLong()).collect(Collectors.toSet());
        PathMaps.prepareNodes(level, nodeLongs);
    }
}
