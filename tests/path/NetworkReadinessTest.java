package net.rasanovum.nexus.minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.rasanovum.nexus.GraphChange;
import net.rasanovum.nexus.GraphReplica;
import net.rasanovum.nexus.GraphSnapshot;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;

/** Real managed-replica checks; requests are inspected without a running connection. */
public final class NetworkReadinessTest {
    public static void run() {
        MinecraftNetwork<Node, PathGraph> network = PathNetwork.TYPE;
        packetBudgets(network);
        NetworkSyncRequest first = network.beginClientSync(Level.OVERWORLD);
        BufferCodec<NetworkSyncRequest> requests =
                new BufferCodec<>((buffer, value) -> value.write(buffer), NetworkSyncRequest::read);
        require(requests.decode(requests.encode(first)).equals(first), "handshake lost its dimension or session");
        var canceled = network.whenReady().toCompletableFuture();
        canceled.cancel(false);
        var waiting = network.whenReady().toCompletableFuture();
        require(!waiting.isDone(), "one caller canceled shared readiness");

        PathGraph server = new PathGraph();
        server.createConnectedPath(
                List.of(
                        new Node.NodeData(new BlockPos(0, 64, 0), 1, NodeType.TELEPORT),
                        new Node.NodeData(new BlockPos(1, 64, 0), 1, NodeType.TELEPORT)),
                UUID.randomUUID());
        var parts =
                GraphReplica.split(GraphReplica.Mode.SNAPSHOT, network.codec().snapshots(server, true), List.of(), 1);
        network.accept(first.dimension(), first.session(), parts.get(0));
        require(!waiting.isDone() && !network.ready(), "partial snapshot marked ready");
        require(network.client().nodes().isEmpty(), "partial snapshot exposed nodes");
        network.accept(first.dimension(), first.session(), parts.get(1));
        require(waiting.join() == network.client() && network.ready(), "complete snapshot did not publish readiness");
        require(network.whenReady().toCompletableFuture().isDone(), "ready graph waited again");

        long position = new BlockPos(0, 64, 0).asLong();
        Node originalNode = network.client().node(position).orElseThrow();
        var originalScope = network.client().getOrDiscoverNetwork(originalNode);
        UUID newOwner = UUID.randomUUID();
        var edit = server.setRecord(position, PathNetwork.OWNER, newOwner);
        var metadata = GraphReplica.split(
                GraphReplica.Mode.METADATA, server.recordSnapshots(edit.recordPositions()), List.of(), 1).get(0);
        BufferCodec<NetworkSyncPacket> packets =
                new BufferCodec<>((buffer, value) -> value.write(buffer), NetworkSyncPacket::read);
        NetworkSyncPacket metadataPacket =
                NetworkSyncPacket.prepare(network.id(), first.dimension(), network.codec(), List.of(metadata))
                        .get(0).packet(network.id(), first.dimension(), first.session());
        NetworkSyncPacket restoredMetadata = packets.decode(packets.encode(metadataPacket));
        require(restoredMetadata.part().mode() == GraphReplica.Mode.METADATA, "record edit lost its packet mode");
        require(
                restoredMetadata.part().components().get(0).nodes().size() == 1,
                "record edit sent unchanged nodes");
        require(
                restoredMetadata.part().components().get(0).nodes().get(0).connections().length == 0,
                "record edit sent topology");
        int[] publications = {0};
        network.onClientChange((dimension, change, replaced) -> {
            if (change.kind() == GraphChange.Kind.METADATA) {
                require(!replaced, "record edit reported a full replacement");
                publications[0]++;
            }
        });
        network.accept(restoredMetadata.dimension(), restoredMetadata.session(), restoredMetadata.part());
        require(network.client().records().get(position, PathNetwork.OWNER).orElseThrow().equals(newOwner),
                "record packet did not update its value");
        require(network.client().node(position).orElseThrow() == originalNode, "record packet replaced the node");
        require(network.client().getOrDiscoverNetwork(originalNode) == originalScope, "record packet rebuilt scope bounds");
        network.accept(restoredMetadata.dimension(), restoredMetadata.session(), restoredMetadata.part());
        require(publications[0] == 1, "unchanged record packet published again");

        NetworkSyncRequest second = network.beginClientSync(Level.NETHER);
        var abandoned = network.whenReady().toCompletableFuture();
        NetworkSyncRequest third = network.beginClientSync(Level.OVERWORLD);
        require(abandoned.isCompletedExceptionally(), "dimension reset retained pending callers");
        var current = network.whenReady().toCompletableFuture();
        network.accept(first.dimension(), first.session(), parts.get(0));
        network.accept(first.dimension(), first.session(), parts.get(1));
        require(
                !current.isDone() && network.client().nodes().isEmpty(),
                "old same-dimension session satisfied readiness");
        var empty = GraphReplica.<Node>split(GraphReplica.Mode.SNAPSHOT, List.of(), List.of(), 1)
                .get(0);
        network.accept(second.dimension(), second.session(), empty);
        require(!current.isDone(), "old dimension satisfied readiness");
        var delta = GraphReplica.<Node>split(GraphReplica.Mode.DELTA, List.of(), List.of(), 1)
                .get(0);
        network.accept(third.dimension(), third.session(), delta);
        require(!current.isDone(), "delta established initial readiness");
        network.accept(third.dimension(), third.session(), metadata);
        require(!current.isDone(), "record edit established initial readiness");
        NetworkSyncPacket packet = NetworkSyncPacket.prepare(network.id(), third.dimension(), network.codec(), List.of(empty))
                .get(0).packet(network.id(), third.dimension(), third.session());
        NetworkSyncPacket restored = packets.decode(packets.encode(packet));
        require(restored.networkId().equals(packet.networkId()) && restored.dimension().equals(packet.dimension())
                        && restored.session().equals(packet.session()) && restored.part().equals(empty), "snapshot packet lost its session identity");
        network.accept(restored.dimension(), restored.session(), restored.part());
        require(current.join().nodes().isEmpty() && network.ready(), "empty initial snapshot was not ready");

        network.beginClientSync(Level.OVERWORLD);
        var disconnected = network.whenReady().toCompletableFuture();
        network.clearClient();
        require(disconnected.isCompletedExceptionally() && !network.ready(), "disconnect did not cancel readiness");
        System.out.println(
                "NetworkReadinessTest passed: atomic snapshots, record edits, empty graph, readiness, and stale sessions");
    }

    private static void packetBudgets(MinecraftNetwork<Node, PathGraph> network) {
        List<GraphSnapshot.Entry<Node>> entries = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            long[] connections = new long[299];
            int index = 0;
            for (int j = 0; j < 300; j++) {
                if (i != j) {
                    connections[index++] = new BlockPos(j, 64, 100).asLong();
                }
            }
            entries.add(new GraphSnapshot.Entry<>(new Node(new BlockPos(i, 64, 100).asLong(), 1), connections, Map.of()));
        }
        var snapshot = new GraphSnapshot<>(UUID.randomUUID(), entries);
        BufferCodec<NetworkSyncPacket> packets = new BufferCodec<>((buffer, packet) -> packet.write(buffer), NetworkSyncPacket::read);
        var parts = NetworkSyncPacket.prepare(network.id(), Level.OVERWORLD, network.codec(),
                GraphReplica.split(GraphReplica.Mode.SNAPSHOT, List.of(snapshot), List.of(), 1200));
        require(parts.size() > 1, "node count alone must not determine packet size");
        PathGraph copy = new PathGraph();
        GraphReplica<Node> replica = new GraphReplica<>(copy);
        for (int index = 0; index < parts.size(); index++) {
            var part = parts.get(index);
            byte[] bytes = packets.encode(part.packet(network.id(), Level.OVERWORLD, UUID.randomUUID()));
            require(bytes.length <= NetworkSyncPacket.MAX_BYTES, "encoded packet exceeded byte budget");
            @SuppressWarnings("unchecked")
            var decoded = (GraphReplica.Part<Node>) packets.decode(bytes).part();
            require(decoded.index() == index && decoded.count() == parts.size(), "byte splitting lost final part numbering");
            replica.accept(decoded);
            require(copy.size() == (index == parts.size() - 1 ? 300 : 0), "byte splitting published a partial graph");
        }
        require(copy.node(entries.get(0).node().getPos()).orElseThrow().getConnectedNodes().size() == 299,
                "byte splitting lost adjacency across parts");

        List<UUID> deleted = new ArrayList<>();
        for (int i = 0; i < 40_000; i++) {
            deleted.add(new UUID(0, i));
        }
        for (var snapshots : List.of(List.<GraphSnapshot<Node>>of(), List.of(snapshot))) {
            var changes = NetworkSyncPacket.prepare(network.id(), Level.OVERWORLD, network.codec(),
                    GraphReplica.split(GraphReplica.Mode.DELTA, snapshots, deleted, 1200));
            List<UUID> restored = new ArrayList<>();
            for (var part : changes) {
                byte[] bytes = packets.encode(part.packet(network.id(), Level.OVERWORLD, UUID.randomUUID()));
                require(bytes.length <= NetworkSyncPacket.MAX_BYTES, "deletions escaped the byte budget");
                restored.addAll(packets.decode(bytes).part().deleted());
            }
            require(restored.equals(deleted), "deletion splitting lost identifiers");
        }
        var oversized = new GraphSnapshot<>(UUID.randomUUID(), List.of(
                new GraphSnapshot.Entry<>(new Node(0, 1), new long[65536], Map.of())));
        try {
            NetworkSyncPacket.prepare(network.id(), Level.OVERWORLD, network.codec(),
                    GraphReplica.split(GraphReplica.Mode.SNAPSHOT, List.of(oversized), List.of(), 1200));
            throw new AssertionError("An indivisible oversized entry was sent");
        } catch (IllegalArgumentException expected) {
            require(expected.getMessage().contains("byte packet budget"), "unexpected rejection: " + expected);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
