package net.rasanovum.viaromana.path;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.rasanovum.nexus.minecraft.BufferCodec;

/** The server derives ownership separately from client-editable fields. */
public record LinkRequest(BlockPos signPos, BlockPos nodePos, DestinationSettings settings) {
    public static final BufferCodec<LinkRequest> CODEC = new BufferCodec<>(
            (buffer, request) -> {
                buffer.writeBlockPos(request.signPos());
                buffer.writeBlockPos(request.nodePos());
                DestinationSettings.CODEC.write(buffer, request.settings());
            },
            buffer -> new LinkRequest(
                    buffer.readBlockPos(), buffer.readBlockPos(), DestinationSettings.CODEC.read(buffer)));

    public LinkRequest {
        signPos = signPos.immutable();
        nodePos = nodePos.immutable();
        Objects.requireNonNull(settings);
    }
}
