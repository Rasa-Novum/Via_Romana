package net.rasanovum.viaromana.charting;

import net.minecraft.core.BlockPos;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.NodeType;

public record ChartingSample(BlockPos pos, float quality, NodeType previewType, NodeType commitType) {
    public ChartingSample {
        previewType = previewType != null ? previewType : NodeType.CHARTING_PREVIEW;
        commitType = commitType != null ? commitType : NodeType.TELEPORT;
    }

    public ChartingSample(BlockPos pos, float quality) {
        this(pos, quality, NodeType.CHARTING_PREVIEW, NodeType.TELEPORT);
    }

    public Node.NodeData previewNode() {
        return new Node.NodeData(pos, quality, previewType);
    }

    public Node.NodeData commitNode() {
        return new Node.NodeData(pos, quality, commitType);
    }
}
