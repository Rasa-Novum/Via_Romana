package net.rasanovum.viaromana.path;

import java.util.ArrayList;
import java.util.Collections;
import net.rasanovum.nexus.GraphSnapshot;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.rasanovum.nexus.minecraft.BufferCodec;
import net.rasanovum.nexus.minecraft.NetworkEdits;
import net.rasanovum.nexus.minecraft.WalkPathPacket;
import net.rasanovum.viaromana.group.GroupRegistry;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.api.group.GroupEmblem;
import net.rasanovum.viaromana.api.client.travel.DestinationPickerContext;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationOption;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationPresentationPayload;
import net.rasanovum.viaromana.api.travel.RouteApi.RoutePlan;
import net.rasanovum.viaromana.charting.ChartingService;
import net.rasanovum.rosetta.network.PacketBuffers;
import net.rasanovum.rosetta.network.PacketPages;
import net.rasanovum.viaromana.network.packets.DestinationModeS2C;
import net.rasanovum.viaromana.network.packets.DestinationResponseS2C;
import net.rasanovum.viaromana.travel.TravelRegistry;
import net.rasanovum.viaromana.network.packets.GroupSyncS2C;

public final class ReleaseSafetyTest {
    public static void run(Node node, DestinationMetadata destination) {
        privateRows(node, destination);
        diskComponentLimit();
        packetLimits();
        destinationMode();
        groupLimits();
        RoutePlan quote = RoutePlan.deferred(123.5, () -> {
            throw new AssertionError("price preview resolved a node list");
        });
        require(!quote.isEmpty() && quote.distance() == 123.5);
        var option = DestinationOption.from(node, destination, quote, List.of());
        require(option.position().equals(node.getBlockPos()) && option.distance() == 123.5);
        require(option.name().equals(destination.settings().name()) && option.icon().equals(destination.settings().icon()));
        System.out.println(
                "ReleaseSafetyTest passed: privacy revocation, paged picker snapshots, discovery mode, walking and chart limits, deferred distance");
    }

    private static void privateRows(Node node, DestinationMetadata destination) {
        PathGraph graph = new PathGraph();
        UUID other = UUID.randomUUID();
        graph.connectPath(List.of(node), ignored -> Map.of(PathNetwork.OWNER, destination.privateOwner()));
        graph.setDestination(node.getPos(), destination);
        var snapshot = graph.snapshot(graph.component(node.getPos()).id(), true);
        var hidden = snapshot.filterRecords(row -> PathNetwork.visibleRecords(row, other));
        require(hidden.nodes().get(0).records().isEmpty());
        var transaction = List.of(snapshot);
        require(GraphSnapshot.filterRecords(transaction,
                row -> PathNetwork.visibleRecords(row, destination.privateOwner())) == transaction);
        var filtered = GraphSnapshot.filterRecords(transaction, row -> PathNetwork.visibleRecords(row, other));
        require(filtered != transaction && filtered.getFirst().nodes().getFirst().records().isEmpty());
        require(!snapshot.nodes().getFirst().records().isEmpty());
        PathGraph client = new PathGraph();
        client.apply(true, List.of(), List.of(snapshot));
        var delta = graph.recordSnapshots(List.of(node.getPos())).getFirst()
                .filterRecords(row -> PathNetwork.visibleRecords(row, other));
        client.applyMetadata(List.of(delta));
        require(client.getDestination(node.getPos()).isEmpty() && client.node(node.getPos()).isPresent());
        require(client.records().get(node.getPos(), PathNetwork.OWNER).isEmpty());
    }

    private static void diskComponentLimit() {
        PathGraph graph = new PathGraph();
        List<GraphSnapshot<Node>> snapshots = new ArrayList<>();
        for (int i = 1; i <= 65_537; i++) {
            var row = new GraphSnapshot.Entry<>(new Node(i, 1), new long[0], Map.of());
            snapshots.add(new GraphSnapshot<>(new UUID(0, i), List.of(row)));
        }
        graph.apply(true, List.of(), snapshots);
        snapshots.clear();
        var codec = PathNetwork.TYPE.codec();
        CompoundTag saved = codec.save(graph, new CompoundTag());
        graph.clear();
        codec.load(graph, saved);
        require(graph.components().size() == 65_537);
    }

    private static void destinationMode() {
        TravelRegistry.initBuiltIns();
        var codec = new BufferCodec<DestinationModeS2C>((buffer, packet) -> packet.write(buffer), DestinationModeS2C::new);
        require(codec.decode(codec.encode(new DestinationModeS2C(TravelRegistry.supportsLocalPicker()))).localPicker());
        TravelRegistry.registerDestinationFilter(context -> false);
        require(!codec.decode(codec.encode(new DestinationModeS2C(TravelRegistry.supportsLocalPicker()))).localPicker());
    }

    private static void packetLimits() {
        var sample = new Node.NodeData(BlockPos.ZERO, 1, NodeType.TELEPORT);
        var shortPath = Collections.nCopies(1600, sample);
        var longPath = Collections.nCopies(1700, sample);
        require(NetworkEdits.fits(ChartingService.EDIT, Level.OVERWORLD, new ChartingService.Request(shortPath, List.of())));
        require(!NetworkEdits.fits(ChartingService.EDIT, Level.OVERWORLD, new ChartingService.Request(longPath, List.of())));
        ResourceLocation id = ResourceLocation.parse("test:provider");
        rejects(() -> new WalkPathPacket(id, Collections.nCopies(65_537, BlockPos.ZERO), "", ""));
        var walk = new WalkPathPacket(id, Collections.nCopies(65_536, BlockPos.ZERO), "", "");
        var walkCodec = new BufferCodec<WalkPathPacket>((buffer, packet) -> packet.write(buffer), WalkPathPacket::read);
        require(walkCodec.decode(walkCodec.encode(walk)).equals(walk));

        CompoundTag data = new CompoundTag();
        data.putByteArray("content", new byte[8192]);
        var payload = new DestinationPresentationPayload(id, data);
        require(DestinationResponseS2C.payloadBytes(payload) == 0);
        data.putByteArray("content", new byte[7000]);
        require(DestinationResponseS2C.payloadBytes(payload) > 0);
        var payloads = new ArrayList<>(List.of(payload));
        var entry = new DestinationOption(BlockPos.ZERO, "Town", 1, DestinationIcon.HOUSE, payloads);
        payloads.clear();
        require(entry.presentationPayloads().equals(List.of(payload)));
        var packets = DestinationResponseS2C.pages(Collections.nCopies(160, entry), null, BlockPos.ZERO, UUID.randomUUID());
        require(packets.size() == 3 && packets.getLast().last());
        List<DestinationOption> received = new ArrayList<>();
        var codec = new BufferCodec<DestinationResponseS2C>((buffer, packet) -> packet.write(buffer), DestinationResponseS2C::new);
        for (var packet : packets) {
            byte[] bytes = codec.encode(packet);
            var decoded = codec.decode(bytes);
            require(packet.offset() == received.size() && bytes.length <= PacketPages.MAX_BYTES && packet.equals(decoded));
            received.addAll(decoded.destinations());
        }
        var picker = new DestinationPickerContext(received, null, BlockPos.ZERO, packets.getFirst().networkId());
        received.clear();
        require(picker.destinations().equals(Collections.nCopies(160, entry)));
    }

    private static void groupLimits() {
        CompoundTag tag = new CompoundTag();
        tag.putByteArray("content", new byte[8192]);
        var type = ResourceLocation.parse("test:emblem");
        rejects(() -> GroupEmblem.fromNbt(new GroupEmblem(type, tag).toNbt()));
        tag.putByteArray("content", new byte[7000]);
        var group = new Group(UUID.randomUUID(), null, "Town", new GroupEmblem(type, tag), null,
                Group.Governance.CLOSED, null, null, null, null);
        var saved = group.toNbt();
        saved.putString("governance", "unrecognized");
        require(Group.fromNbt(saved).governance() == Group.Governance.CLOSED);
        var header = new GroupSyncS2C(Level.OVERWORLD, GroupSyncS2C.Mode.DELETE, UUID.randomUUID(), List.of());
        var pages = PacketPages.split(Collections.nCopies(160, group),
                PacketBuffers.encodedSize(PacketPages.MAX_BYTES, header::write), GroupRegistry.MAX_GROUPS, Group.CODEC::write);
        require(pages.size() == 3);
        for (var page : pages) {
            var packet = new GroupSyncS2C(Level.OVERWORLD, header.mode(), header.deletedId(), page);
            PacketBuffers.encodedSize(PacketPages.MAX_BYTES, packet::write);
        }
    }

    private static void require(boolean valid) {
        if (!valid) throw new AssertionError("Release safety invariant failed");
    }

    private static void rejects(Runnable test) {
        try {
            test.run();
        } catch (RuntimeException expected) {
            return;
        }
        throw new AssertionError("Oversized data accepted");
    }
}
