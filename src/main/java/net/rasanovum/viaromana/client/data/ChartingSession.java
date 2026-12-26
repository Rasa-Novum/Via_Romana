package net.rasanovum.viaromana.client.data;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.rasanovum.nexus.EditSession;
import net.rasanovum.rosetta.network.PacketBuffers;
import net.rasanovum.nexus.minecraft.NetworkEdits;
import net.rasanovum.viaromana.api.charting.ChartingApi;
import net.rasanovum.viaromana.charting.ChartingSample;
import net.rasanovum.viaromana.charting.ChartingService;
import net.rasanovum.viaromana.client.HudMessageManager;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.LinkRequest;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.util.PathUtils;

public class ChartingSession {

    private static final String SEGMENT_FULL = "message.via_romana.finish_segment";
    private final EditSession<ChartingSample> edit =
            new EditSession<>(sample -> sample.pos().asLong());
    private List<NodeData> previewNodes;

    public void addSample(ChartingSample sample) {
        if (isPending()) return;
        edit.add(sample);
        previewNodes = null;
    }

    public Component rejection(ChartingSample next) {
        List<NodeData> nodes = new ArrayList<>(getCommitNodes());
        if (next != null) nodes.add(next.commitNode());
        Level level = Minecraft.getInstance().level;
        if (!fits(level.dimension(), nodes, getLinks())) return Component.translatable(SEGMENT_FULL);
        List<NodeData> preview = new ArrayList<>(getPreviewNodes());
        if (next != null) preview.add(next.previewNode());
        try {
            PacketBuffers.encodedSize(NetworkEdits.MAX_REQUEST_BYTES, buffer -> NodeData.CODEC.write(buffer, preview));
        } catch (RuntimeException error) {
            return Component.translatable(SEGMENT_FULL);
        }
        return ChartingApi.preview(level, PathNetwork.TYPE.client(), nodes);
    }

    private static boolean fits(ResourceKey<Level> dimension, List<NodeData> nodes, List<LinkRequest> links) {
        return NetworkEdits.fits(ChartingService.EDIT, dimension,
                new ChartingService.Request(nodes, links));
    }

    public boolean isActive() {
        return edit.active();
    }

    public boolean isPending() {
        return edit.pending();
    }

    public void submit() {
        if (!edit.active()) {
            return;
        }
        UUID request = NetworkEdits.submit(
                ChartingService.EDIT, new ChartingService.Request(getCommitNodes(), getLinks()), result -> {
                    // A late acknowledgement must never clear a newer proposal.
                    if (!edit.pending()) return;
                    edit.acknowledge(result.request(), result.accepted());
                    if (result.accepted() && !edit.pending()) {
                        previewNodes = null;
                        ChartingApi.clearClient();
                        HudMessageManager.queueMessage("message.via_romana.finish_charting");
                    }
                });
        edit.submitted(request);
    }

    public BlockPos lastNodePos() {
        return edit.samples().isEmpty()
                ? null
                : edit.samples().get(edit.samples().size() - 1).pos();
    }

    public boolean hasEnoughNodes() {
        return edit.samples().size() >= 2;
    }

    public boolean isWithinFinishReach(Entity entity) {
        return PathUtils.isWithinChartReach(entity, lastNodePos());
    }

    public List<NodeData> getPreviewNodes() {
        if (previewNodes == null) {
            previewNodes =
                    edit.samples().stream().map(ChartingSample::previewNode).toList();
        }
        return previewNodes;
    }

    public List<NodeData> getCommitNodes() {
        return edit.samples().stream().map(ChartingSample::commitNode).toList();
    }

    public boolean isTemporaryNode(BlockPos pos) {
        return edit.samples().stream().anyMatch(sample -> sample.pos().equals(pos));
    }

    public Optional<NodeData> getNearestCommitNode(BlockPos origin, double maxDistance) {
        return edit.nearest(origin.asLong(), maxDistance).map(ChartingSample::commitNode);
    }

    /** True consumes the request even if the pending path has no room for the link. */
    public boolean stageLink(ResourceKey<Level> dimension, LinkRequest linkData) {
        if (isPending()) return false;
        Optional<LinkRequest> previous = getLinkForSign(linkData.signPos());
        if (!isTemporaryNode(linkData.nodePos()) && previous.isEmpty()) return false;
        List<LinkRequest> links = new ArrayList<>(getLinks());
        links.removeIf(old -> old.nodePos().equals(linkData.nodePos()) || old.signPos().equals(linkData.signPos()));
        links.add(linkData);
        if (!fits(dimension, getCommitNodes(), links)) {
            HudMessageManager.queueMessage(SEGMENT_FULL);
            return true;
        }
        previous.ifPresent(this::removeLink);
        edit.setRecord(
                linkData.nodePos().asLong(),
                PathNetwork.DESTINATION,
                new DestinationMetadata(linkData.signPos().asLong(), null, linkData.settings()));
        return true;
    }

    private void removeLink(LinkRequest linkData) {
        edit.setRecord(linkData.nodePos().asLong(), PathNetwork.DESTINATION, null);
    }

    public boolean removeStagedLink(BlockPos signPos) {
        if (isPending()) return false;
        Optional<LinkRequest> link = getLinkForSign(signPos);
        link.ifPresent(this::removeLink);
        return link.isPresent();
    }

    public List<LinkRequest> getLinks() {
        return edit.records().keys(PathNetwork.DESTINATION, PathNetwork.SIGN).stream()
                .map(sign -> getLinkForSign(BlockPos.of(sign)).orElseThrow())
                .toList();
    }

    public Optional<LinkRequest> getLinkForNode(BlockPos nodePos) {
        return edit.records()
                .get(nodePos.asLong(), PathNetwork.DESTINATION)
                .map(meta -> new LinkRequest(BlockPos.of(meta.signPos()), nodePos, meta.settings()));
    }

    public Optional<LinkRequest> getLinkForSign(BlockPos signPos) {
        var nodes = edit.records().indexed(PathNetwork.DESTINATION, PathNetwork.SIGN, signPos.asLong());
        return nodes.isEmpty()
                ? Optional.empty()
                : getLinkForNode(BlockPos.of(nodes.iterator().nextLong()));
    }

    public boolean isNodeLinked(BlockPos nodePos) {
        return edit.records().get(nodePos.asLong(), PathNetwork.DESTINATION).isPresent();
    }

    public boolean isSignLinked(BlockPos signPos) {
        return !edit.records().indexed(PathNetwork.DESTINATION, PathNetwork.SIGN, signPos.asLong()).isEmpty();
    }

    public void clear() {
        ChartingApi.clearClient();
        edit.clear();
        previewNodes = null;
    }
}
