package net.rasanovum.viaromana.client.data;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.rasanovum.nexus.EditSession;
import net.rasanovum.nexus.minecraft.NetworkEdits;
import net.rasanovum.viaromana.api.charting.ChartingApi;
import net.rasanovum.viaromana.charting.ChartingSample;
import net.rasanovum.viaromana.charting.ChartingService;
import net.rasanovum.viaromana.client.HudMessageManager;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.LinkRequest;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.util.PathUtils;

public class ChartingSession {

    private static final String SEGMENT_FULL = "message.via_romana.finish_segment";
    private final EditSession<ChartingSample> edit = new EditSession<>(sample -> sample.pos().asLong());
    private List<NodeData> previewNodes;
    private ResourceKey<Level> checkedDimension;
    private int checkedThrough;

    public void addSample(ChartingSample sample) {
        if (isPending()) return;
        if (sample.commitType() != NodeType.TELEPORT) checkedThrough = 0;
        edit.add(sample);
        previewNodes = null;
    }

    public Component rejection(ChartingSample next) {
        Level level = Minecraft.getInstance().level;
        var dimension = level.dimension();
        if (next != null && next.commitType() == NodeType.TELEPORT && !ChartingApi.hasRules()) {
            return fitsWalkingSample(dimension, next) ? null : Component.translatable(SEGMENT_FULL);
        }
        List<NodeData> nodes = commitNodes(next);
        if (!fits(dimension, nodes, getLinks())) return Component.translatable(SEGMENT_FULL);
        return ChartingApi.preview(level, PathNetwork.TYPE.client(), nodes);
    }

    private boolean fitsWalkingSample(ResourceKey<Level> dimension, ChartingSample next) {
        if (dimension == checkedDimension && edit.samples().size() < checkedThrough) return true;
        List<NodeData> nodes = commitNodes(next);
        var links = getLinks();
        if (!fits(dimension, nodes, links)) return false;

        int count = nodes.size();
        for (int extra = Math.min(count, NodeData.MAX_NODES - count); extra > 0; extra /= 2) {
            nodes.addAll(Collections.nCopies(extra, nodes.get(count - 1)));
            if (fits(dimension, nodes, links)) break;
            nodes.subList(count, nodes.size()).clear();
        }
        checkedDimension = dimension;
        checkedThrough = nodes.size();
        return true;
    }

    private static boolean fits(ResourceKey<Level> dimension, List<NodeData> nodes, List<LinkRequest> links) {
        return NetworkEdits.fits(ChartingService.EDIT, dimension,
                new ChartingService.Request(nodes, links));
    }

    public boolean isActive() { return edit.active(); }

    public boolean isPending() { return edit.pending(); }

    public void submit() {
        if (!edit.active()) return;
        UUID request = NetworkEdits.submit(
                ChartingService.EDIT, new ChartingService.Request(commitNodes(null), getLinks()), result -> {
                    if (!edit.pending()) return;
                    edit.acknowledge(result.request(), result.accepted());
                    if (result.accepted() && !edit.pending()) {
                        resetPreview();
                        HudMessageManager.queueMessage("message.via_romana.finish_charting");
                    }
                });
        edit.submitted(request);
    }

    public BlockPos lastNodePos() {
        var samples = edit.samples();
        return samples.isEmpty() ? null : samples.get(samples.size() - 1).pos();
    }

    public boolean hasEnoughNodes() {
        return edit.samples().size() >= 2;
    }

    public boolean isWithinFinishReach(Entity entity) {
        return PathUtils.isWithinChartReach(entity, lastNodePos());
    }

    public List<NodeData> getPreviewNodes() {
        if (previewNodes == null) {
            previewNodes = edit.samples().stream().map(ChartingSample::previewNode).toList();
        }
        return previewNodes;
    }

    private List<NodeData> commitNodes(ChartingSample next) {
        var samples = edit.samples();
        List<NodeData> nodes = new ArrayList<>(samples.size() + 1);
        for (var sample : samples) nodes.add(sample.commitNode());
        if (next != null) nodes.add(next.commitNode());
        return nodes;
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
        if (!fits(dimension, commitNodes(null), links)) {
            HudMessageManager.queueMessage(SEGMENT_FULL);
            return true;
        }
        checkedThrough = 0;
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
        edit.clear();
        resetPreview();
    }

    private void resetPreview() {
        checkedThrough = 0;
        previewNodes = null;
        ChartingApi.clearClient();
    }
}
