package net.rasanovum.viaromana.path;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.rasanovum.nexus.NetworkNode;
import net.rasanovum.nexus.minecraft.BufferCodec;

public final class Node extends NetworkNode {
    public static final BufferCodec<List<Node>> CODEC = BufferCodec.palettedList(
            4_000_000,
            Node::getType,
            NodeType.CODEC,
            (buffer, node) -> {
                buffer.writeLong(node.getPos());
                buffer.writeFloat(node.quality);
                buffer.writeByte(0); // Reserved byte in existing save and network payloads.
            },
            (buffer, type) -> {
                long position = buffer.readLong();
                float quality = buffer.readFloat();
                buffer.readUnsignedByte();
                return new Node(position, quality, type);
            });

    public record NodeData(BlockPos pos, float quality, NodeType type) {
        public static final int MAX_NODES = 4096;
        public static final BufferCodec<List<NodeData>> CODEC = BufferCodec.palettedList(
                MAX_NODES,
                NodeData::type,
                NodeType.CODEC,
                (buffer, node) -> {
                    buffer.writeBlockPos(node.pos());
                    buffer.writeFloat(node.quality());
                    buffer.writeFloat(0.0f); // Reserved float in existing charting packets.
                },
                (buffer, type) -> {
                    BlockPos pos = buffer.readBlockPos();
                    float quality = buffer.readFloat();
                    buffer.readFloat();
                    return new NodeData(pos, quality, type);
                });

        public NodeData {
            pos = pos.immutable();
            type = type != null ? type : NodeType.TELEPORT;
        }

        public Node create() {
            return new Node(pos.asLong(), quality, type);
        }
    }

    private final float quality;
    private final NodeType type;

    public Node(long position, float quality) {
        this(position, quality, NodeType.TELEPORT);
    }

    public Node(long position, float quality, NodeType type) {
        super(position);
        this.quality = quality;
        this.type = type != null ? type : NodeType.TELEPORT;
    }

    public BlockPos getBlockPos() {
        return BlockPos.of(getPos());
    }

    public float getQuality() {
        return quality;
    }

    public NodeType getType() {
        return type;
    }

    @Override
    public Node detached() {
        return new Node(getPos(), quality, type);
    }
}
