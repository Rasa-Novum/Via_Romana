package net.rasanovum.viaromana.util;

import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.client.data.ChartingSession;
import net.rasanovum.viaromana.network.packets.SignLinkRequestC2S;
import net.rasanovum.viaromana.network.packets.ChartVisitC2S;
import net.rasanovum.viaromana.network.packets.SignUnlinkRequestC2S;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.DestinationSettings;
import net.rasanovum.viaromana.path.DestinationLinkType;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.client.gui.LinkSignScreen;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.ViaRomanaPermissions;
import net.rasanovum.viaromana.core.LinkHandler;
import net.rasanovum.viaromana.path.LinkRequest;

import java.util.Optional;

public class SignEditHelper {
    public static Button createLinkButton(Screen screen, BlockPos signPos, int yOffset) {
        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (player == null || minecraft.level == null || !LinkHandler.isSignBlock(minecraft.level, signPos)) return null;

        if (!ViaRomanaPermissions.has(player, ViaRomanaPermissions.LINK)) return null;

        PathGraph graph = PathNetwork.TYPE.client();
        ChartingSession charting = ClientGraphContext.getInstance().getCharting();
        if (charting.isPending()) return null;
        Optional<Node> linkedNode = graph.getNodeBySignPos(signPos);
        boolean staged = charting.isSignLinked(signPos);

        if (linkedNode.isPresent() || staged) {
            if (!staged && !LinkHandler.canEditDestination(player, graph, linkedNode.get().getPos())) {
                return button(screen, yOffset, "gui.viaromana.no_access", "gui.viaromana.no_access_tooltip", null, true, false);
            }
            LinkRequest link = LinkHandler.getLinkRequest(player.level(), signPos).orElse(null);
            if (ViaRomanaConfig.no_gui_charting) {
                return button(screen, yOffset, "gui.viaromana.remove_destination",
                        "gui.viaromana.remove_destination_tooltip", link, true, true);
            }
            return button(screen, yOffset, "gui.viaromana.edit_destination",
                    "gui.viaromana.edit_destination_tooltip", link, true, true);
        }

        double range = PathUtils.linkRange();
        Optional<Node> nearestPersistent = graph.nearest(signPos.asLong(), range,
                node -> graph.getDestination(node.getPos()).isEmpty()
                        && LinkHandler.canEditDestination(player, graph, node.getPos()));
        Optional<NodeData> nearestTemp = charting.getNearestCommitNode(signPos, range)
                .filter(node -> !charting.isNodeLinked(node.pos()));
        Optional<BlockPos> nearest = selectClosest(signPos, nearestPersistent, nearestTemp);
        LinkRequest link = nearest.map(nodePos -> new LinkRequest(signPos, nodePos, new DestinationSettings(
                DestinationLinkType.DESTINATION,
                Component.translatable("gui.viaromana.default_destination_name").getString(),
                DestinationIcon.SIGNPOST, null, null))).orElse(null);

        return button(screen, yOffset, "gui.viaromana.add_to_path",
                link == null ? "gui.viaromana.place_near_node_tooltip" : "gui.viaromana.add_to_path_tooltip", link, false, link != null);
    }

    private static Button button(Screen screen, int yOffset, String label, String tooltip,
                                 LinkRequest link, boolean linked, boolean enabled) {
        Button button = Button.builder(Component.translatable(label), ignored -> {
            if (link == null) return;
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.player == null) return;
            if (!ViaRomanaConfig.no_gui_charting) {
                ClientCompat.setScreen(minecraft, new LinkSignScreen(minecraft.player, link, linked));
            } else {
                if (linked) submitUnlink(link.signPos());
                else submitLink(link);
                screen.onClose();
            }
        }).bounds(screen.width / 2 - 100, screen.height / 4 + 120 + yOffset, 200, 20)
                .tooltip(Tooltip.create(Component.translatable(tooltip)))
                .build();
        button.active = enabled;
        return button;
    }

    public static void submitLink(LinkRequest link) {
        ChartingSession charting = ClientGraphContext.getInstance().getCharting();
        var level = Minecraft.getInstance().level;
        if (charting.isPending() || level == null) return;
        if (!charting.stageLink(level.dimension(), link)) {
            RosettaNetwork.sendToServer(new SignLinkRequestC2S(link));
        } else if (charting.getLinkForSign(link.signPos()).filter(link::equals).isPresent()) {
            RosettaNetwork.sendToServer(new ChartVisitC2S(ChartVisitC2S.Kind.SIGN, link.nodePos(), link.signPos()));
        }
    }

    public static void submitUnlink(BlockPos signPos) {
        ChartingSession charting = ClientGraphContext.getInstance().getCharting();
        if (charting.isPending()) return;
        if (!charting.removeStagedLink(signPos)) RosettaNetwork.sendToServer(new SignUnlinkRequestC2S(signPos));
    }

    private static Optional<BlockPos> selectClosest(BlockPos origin, Optional<Node> first, Optional<NodeData> second) {
        if (first.isEmpty()) return second.map(NodeData::pos);
        if (second.isEmpty()) return first.map(Node::getBlockPos);
        double firstDist = origin.distSqr(first.get().getBlockPos());
        double secondDist = origin.distSqr(second.get().pos());
        return secondDist < firstDist ? second.map(NodeData::pos) : first.map(Node::getBlockPos);
    }
}
