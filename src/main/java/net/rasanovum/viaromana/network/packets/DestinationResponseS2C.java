package net.rasanovum.viaromana.network.packets;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.rasanovum.rosetta.network.PacketBuffers;
import net.rasanovum.nexus.minecraft.NetworkCodec;
import net.rasanovum.rosetta.network.PacketCollections;
import net.rasanovum.rosetta.network.PacketPages;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationPresentationPayload;
import net.rasanovum.viaromana.path.DestinationIcon;

public record DestinationResponseS2C(
        List<DestinationInfo> destinations, BlockPos signPos, BlockPos sourceNodePos, UUID networkId, int offset, boolean last)
        implements RosettaPacket {

    public static final int MAX_DESTINATIONS = 65_536;
    public static final int MAX_PAYLOADS = 8;
    public static final int MAX_PRESENTATION_BYTES = 8 * 1024 * 1024;
    private static final int MAX_PAYLOAD_BYTES = 8192;

    public static List<DestinationResponseS2C> pages(List<DestinationInfo> entries, BlockPos sign, BlockPos source, UUID id) {
        NetworkCodec.bounded(entries.size(), MAX_DESTINATIONS);
        // Two nullable positions, UUID, offset and final-page flag.
        var pages = PacketPages.split(entries, 18 + 16 + 4 + 1, MAX_DESTINATIONS, (buffer, entry) -> entry.write(buffer));
        List<DestinationResponseS2C> result = new ArrayList<>(pages.size());
        int offset = 0;
        for (var page : pages) {
            result.add(new DestinationResponseS2C(page, sign, source, id, offset, offset + page.size() == entries.size()));
            offset += page.size();
        }
        return result;
    }

    /** Skip malformed payloads without dropping the destination. */
    public static int payloadBytes(DestinationPresentationPayload payload) {
        try {
            if (payload == null || payload.data() == null) return 0;
            return PacketBuffers.encodedSize(MAX_PAYLOAD_BYTES, buffer -> writePayload(buffer, payload));
        } catch (RuntimeException error) {
            return 0;
        }
    }

    private static void writePayload(FriendlyByteBuf buffer, DestinationPresentationPayload payload) {
        int start = buffer.writerIndex();
        buffer.writeUtf(payload.providerId().toString());
        buffer.writeNbt(payload.data());
        NetworkCodec.bounded(buffer.writerIndex() - start, MAX_PAYLOAD_BYTES);
    }

    private static DestinationPresentationPayload readPayload(FriendlyByteBuf buffer) {
        int start = buffer.readerIndex();
        var payload = new DestinationPresentationPayload(RegistryCompat.getLocation(buffer.readUtf()), buffer.readNbt());
        NetworkCodec.bounded(buffer.readerIndex() - start, MAX_PAYLOAD_BYTES);
        return payload;
    }

    private static List<DestinationInfo> readPage(FriendlyByteBuf buffer) {
        NetworkCodec.bounded(buffer.readableBytes(), PacketPages.MAX_BYTES);
        return PacketCollections.read(buffer, MAX_DESTINATIONS, DestinationInfo::new);
    }

    public DestinationResponseS2C(FriendlyByteBuf buf) {
        this(
                readPage(buf),
                PacketCollections.readNullable(buf, in -> in.readBlockPos()),
                PacketCollections.readNullable(buf, in -> in.readBlockPos()),
                buf.readUUID(), buf.readInt(), buf.readBoolean());
    }

    public void write(FriendlyByteBuf buf) {
        int start = buf.writerIndex();
        PacketCollections.write(buf, destinations, (b, dest) -> dest.write(b));
        PacketCollections.writeNullable(buf, signPos, (out, pos) -> out.writeBlockPos(pos));
        PacketCollections.writeNullable(buf, sourceNodePos, (out, pos) -> out.writeBlockPos(pos));
        buf.writeUUID(networkId);
        buf.writeInt(offset);
        buf.writeBoolean(last);
        NetworkCodec.bounded(buf.writerIndex() - start, PacketPages.MAX_BYTES);
    }

    public record DestinationInfo(
            BlockPos position,
            String name,
            double distance,
            DestinationIcon icon,
            List<DestinationPresentationPayload> presentationPayloads) {
        public DestinationInfo(FriendlyByteBuf buf) {
            this(
                    buf.readBlockPos(),
                    buf.readUtf(),
                    buf.readDouble(),
                    DestinationIcon.byKey(buf.readResourceLocation()),
                    PacketCollections.read(buf, MAX_PAYLOADS, DestinationResponseS2C::readPayload));
        }

        public void write(FriendlyByteBuf buf) {
            buf.writeBlockPos(position);
            buf.writeUtf(name);
            buf.writeDouble(distance);
            buf.writeResourceLocation((icon != null ? icon : DestinationIcon.SIGNPOST).key());
            NetworkCodec.bounded(presentationPayloads.size(), MAX_PAYLOADS);
            PacketCollections.write(buf, presentationPayloads, DestinationResponseS2C::writePayload);
        }
    }
}
