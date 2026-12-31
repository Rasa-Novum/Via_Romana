package net.rasanovum.nexus.minecraft;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.rasanovum.nexus.GraphChange;
import net.rasanovum.nexus.GraphReplica;
import net.rasanovum.nexus.GraphSnapshot;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.DestinationLinkType;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.DestinationSettings;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;

/** Real managed-replica checks; requests are inspected without a running connection. */
public final class NetworkReadinessTest {
    public static void run() {
        MinecraftNetwork<Node, PathGraph> network = PathNetwork.TYPE;
        packetBudgets(network);
        NetworkSyncRequest first = network.beginClientSync(Level.OVERWORLD, Runnable::run, Runnable::run);
        BufferCodec<NetworkSyncRequest> requests = new BufferCodec<>((buffer, value) -> value.write(buffer), NetworkSyncRequest::read);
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
        var parts = GraphReplica.split(GraphReplica.Mode.SNAPSHOT, network.codec().snapshots(server, true), List.of(), 1);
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
        BufferCodec<NetworkSyncPacket> packets = new BufferCodec<>((buffer, value) -> value.write(buffer), NetworkSyncPacket::read);
        NetworkSyncPacket metadataPacket = NetworkSyncPacket.prepare(network.id(), first.dimension(), network.codec(), List.of(metadata))
                .get(0).packet(network.id(), first.dimension(), first.session());
        NetworkSyncPacket restoredMetadata = packets.decode(packets.encode(metadataPacket));
        require(restoredMetadata.part().mode() == GraphReplica.Mode.METADATA, "record edit lost its packet mode");
        require(
                restoredMetadata.part().components().get(0).nodes().size() == 1,
                "record edit sent unchanged nodes");
        require(
                restoredMetadata.part().components().get(0).nodes().get(0).connections().length == 0,
                "record edit sent topology");
        int[] publications = { 0 };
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

        NetworkSyncRequest second = network.beginClientSync(Level.NETHER, Runnable::run, Runnable::run);
        var abandoned = network.whenReady().toCompletableFuture();
        NetworkSyncRequest third = network.beginClientSync(Level.OVERWORLD, Runnable::run, Runnable::run);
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
                && restored.session().equals(packet.session()) && restored.part().equals(empty),
                "snapshot packet lost its session identity");
        network.accept(restored.dimension(), restored.session(), restored.part());
        require(current.join().nodes().isEmpty() && network.ready(), "empty initial snapshot was not ready");

        network.beginClientSync(Level.OVERWORLD, Runnable::run, Runnable::run);
        var disconnected = network.whenReady().toCompletableFuture();
        network.clearClient();
        require(disconnected.isCompletedExceptionally() && !network.ready(), "disconnect did not cancel readiness");
        workerPublication(network);
        System.out.println(
                "NetworkReadinessTest passed: atomic snapshots, record edits, empty graph, readiness, and stale sessions");
    }

    private static void workerPublication(MinecraftNetwork<Node, PathGraph> network) {
        var worker = new ArrayDeque<Runnable>();
        var owner = new ArrayDeque<Runnable>();
        var graph = new PathGraph();
        var samples = new ArrayList<Node.NodeData>();
        for (int i = 0; i < 1500; i++) samples.add(new Node.NodeData(new BlockPos(i, 64, 0), 1, NodeType.TELEPORT));
        graph.createConnectedPath(samples, null);
        long origin = samples.get(0).pos().asLong();
        var snapshots = network.codec().snapshots(graph, true);
        var parts = GraphReplica.split(GraphReplica.Mode.SNAPSHOT, snapshots, List.of(), 800);
        UUID ownerId = UUID.randomUUID();
        var change = graph.setRecord(origin, PathNetwork.OWNER, ownerId);
        var edit = GraphReplica.split(GraphReplica.Mode.METADATA, graph.recordSnapshots(change.recordPositions()), List.of(), 1).get(0);

        var stale = network.beginClientSync(Level.OVERWORLD, worker::add, owner::add);
        parts.forEach(part -> network.accept(stale.dimension(), stale.session(), part));
        worker.remove().run();
        require(!network.ready() && network.client().size() == 0, "worker touched the live graph");
        var current = network.beginClientSync(Level.OVERWORLD, worker::add, owner::add);
        var ready = network.whenReady().toCompletableFuture();
        parts.forEach(part -> network.accept(current.dimension(), current.session(), part));
        network.accept(current.dimension(), current.session(), edit);
        var editsComplete = NetworkEdits.acknowledge(new NetworkEdits.ResultPacket(UUID.randomUUID(), true));
        require(!editsComplete.isDone(), "edit acknowledgement passed pending publication");
        owner.remove().run();
        require(!ready.isDone() && network.client().size() == 0, "old worker published into a new session");
        worker.remove().run();
        require(!ready.isDone() && network.client().size() == 0, "prepared snapshot published before client callback");
        owner.remove().run();
        require(editsComplete.isDone() && editsComplete.join().accepted(), "publication barrier failed");
        require(ready.join() == network.client() && network.client().size() == samples.size(), "worker result missing");
        require(network.client().records().get(origin, PathNetwork.OWNER).orElseThrow().equals(ownerId),
                "metadata overtook pending snapshot");

        var sign = new BlockPos(0, 65, 0);
        var settings = new DestinationSettings(DestinationLinkType.DESTINATION, "New sign", DestinationIcon.SIGNPOST, null, null);
        graph.setDestination(origin, new DestinationMetadata(sign.asLong(), null, settings));
        var signs = GraphReplica.split(GraphReplica.Mode.METADATA, graph.recordSnapshots(change.recordPositions()), List.of(), 1).get(0);
        var clicks = new ArrayList<Boolean>();
        Runnable click = () -> clicks.add(network.client().getNodeBySignPos(sign).isPresent());
        require(!network.deferUntilPublished(click) && clicks.isEmpty(), "idle lookup should stay inline");
        var update = GraphReplica.split(GraphReplica.Mode.DELTA, snapshots, List.of(), 800);
        network.accept(current.dimension(), current.session(), update.get(0));
        var abandoned = NetworkEdits.acknowledge(new NetworkEdits.ResultPacket(UUID.randomUUID(), true));
        network.accept(current.dimension(), current.session(), update.get(0));
        require(abandoned.isDone() && !abandoned.join().accepted(), "abandoned multipart transaction acknowledged or stranded an edit");
        require(network.deferUntilPublished(click), "partial transaction looked idle");
        network.accept(current.dimension(), current.session(), update.get(1));
        network.accept(current.dimension(), current.session(), signs);
        require(network.ready() && network.deferUntilPublished(click), "queued sign did not defer lookup");
        worker.remove().run();
        require(clicks.isEmpty(), "sign lookup ran before client publication");
        owner.remove().run();
        require(clicks.equals(List.of(false, true)), "lookups did not see their respective publication");

        var bad = new ArrayList<>(snapshots.get(0).nodes());
        bad.set(0, new GraphSnapshot.Entry<>(bad.get(0).node(), new long[0], Map.of()));
        var broken = new GraphSnapshot<>(snapshots.get(0).id(), bad);
        var delta = GraphReplica.split(GraphReplica.Mode.DELTA, List.of(broken), List.of(), 2000).get(0);
        network.accept(current.dimension(), current.session(), delta);
        var rejected = NetworkEdits.acknowledge(new NetworkEdits.ResultPacket(UUID.randomUUID(), true));
        require(network.deferUntilPublished(click), "failed delta was not pending");
        var valid = GraphReplica.split(GraphReplica.Mode.DELTA, snapshots, List.of(), 2000).get(0);
        network.accept(current.dimension(), current.session(), valid);
        long revision = network.revision();
        worker.remove().run();
        owner.remove().run();
        require(network.revision() == revision && network.client().size() == samples.size(), "failed delta leaked changes");
        require(rejected.isDone() && !rejected.join().accepted(), "failed publication acknowledged the edit");
        require(!network.ready() && clicks.size() == 2, "failed delta left a trusted replica or released a click");
        var recovery = network.whenReady().toCompletableFuture();
        worker.remove().run();
        owner.remove().run();
        require(network.revision() == revision + 1 && network.client().getNodeBySignPos(sign).isEmpty(),
                "failed delta blocked recovery");
        require(!recovery.isDone() && !network.ready(), "a later delta masked the need for a full sync");
        parts.forEach(part -> network.accept(current.dimension(), current.session(), part));
        worker.remove().run();
        owner.remove().run();
        require(recovery.isDone() && network.ready(), "replacement snapshot did not restore readiness");
        network.accept(current.dimension(), current.session(), valid);
        require(network.deferUntilPublished(click), "missing deferred click before disconnect");
        network.clearClient();
        worker.remove().run();
        owner.remove().run();
        require(clicks.size() == 2, "old session released a click");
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
