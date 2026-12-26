import io.netty.buffer.Unpooled;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.Arrays;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.nbt.NbtIo;
import net.rasanovum.rosetta.nbt.NbtCompat;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.item.DyeColor;
import net.rasanovum.viaromana.api.group.GroupEmblem;
import net.rasanovum.viaromana.api.group.GroupTerritory;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.api.group.Group.ExternalRef;
import net.rasanovum.viaromana.api.group.Group.Governance;
import net.rasanovum.viaromana.group.GroupRegistry;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.DestinationLinkType;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.DestinationSettings;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.path.ReleaseSafetyTest;

/** Exercises the current on-disk graph format through Minecraft's real NBT runtime. */
public final class PersistenceRoundtripTest {
    private PersistenceRoundtripTest() {}

    public static void main(String[] args) throws Exception {
        BufferCodecTest.run();
        net.rasanovum.nexus.minecraft.NetworkReadinessTest.run();
        LegacyPathDataTest.run();
        LegacyConfigMigrationTest.run();
        AddonApiTest.run();
        Node node = nodeRoundtrip();
        DestinationMetadata destination = destinationRoundtrip();
        codecRoundtrip(node, destination);
        legacyRootFixtures(node, destination);
        ReleaseSafetyTest.run(node, destination);
        pathGraphMutations();
        addonRecordsSurviveDestinationEdits();
        groupRegistryAndCodecRoundtrip();
        System.out.println(
                "PersistenceRoundtripTest passed: codec, record indexes, path claims, group membership indexes, scope invalidation, and group forest");
    }

    private static void groupRegistryAndCodecRoundtrip() {
        UUID continentId = UUID.randomUUID();
        UUID cityId = UUID.randomUUID();
        Group continent = new Group(
                continentId,
                null,
                "Europa",
                GroupEmblem.banner(
                        DyeColor.RED,
                        List.of(new GroupEmblem.BannerLayer(
                                net.rasanovum.rosetta.util.RegistryCompat.getLocation("minecraft:cross"),
                                DyeColor.YELLOW))),
                UUID.randomUUID(),
                Governance.CLOSED,
                new BlockPos(10, 64, 20),
                new ExternalRef(
                        net.rasanovum.rosetta.util.RegistryCompat.getLocation("test:factions"),
                        "europa"),
                new GroupTerritory(
                        0xFF882211,
                        List.of(new GroupTerritory.Polygon(List.of(
                                new GroupTerritory.Point2D(-50, -50),
                                new GroupTerritory.Point2D(50, -50),
                                new GroupTerritory.Point2D(50, 50),
                                new GroupTerritory.Point2D(-50, 50))))),
                0x123456);
        Group city = new Group(
                cityId,
                continentId,
                "Ostia",
                GroupEmblem.icon(net.rasanovum.rosetta.util.RegistryCompat.getLocation("via_romana:house")),
                null,
                Governance.OPEN,
                null,
                null,
                null,
                null);

        byte[] encodedGroup = Group.CODEC.encode(continent);
        Group decodedGroup = Group.CODEC.decode(encodedGroup);
        require(continent.equals(decodedGroup), "Group BufferCodec roundtrip mismatch");

        require(city.equals(Group.CODEC.decode(Group.CODEC.encode(city))),
                "Group codec roundtrip with no color override");
        require(continent.equals(Group.fromNbt(continent.toNbt())), "colored group NBT roundtrip");
        require(!net.rasanovum.rosetta.nbt.NbtCompat.contains(city.toNbt(), "color")
                        && city.equals(Group.fromNbt(city.toNbt())),
                "group NBT without color must remain backwards compatible");

        GroupRegistry registry = new GroupRegistry();
        registry.put(continent);
        registry.put(city);

        var encodedTag = GroupRegistry.CODEC.encodeStart(NbtOps.INSTANCE, registry).result().orElseThrow();
        GroupRegistry restored = GroupRegistry.CODEC.parse(NbtOps.INSTANCE, encodedTag).result().orElseThrow();
        require(restored.all().size() == 2, "GroupRegistry Codec lost entries");
        require(continent.equals(restored.get(continentId).orElseThrow()), "continent mismatch after Codec roundtrip");
        require(city.equals(restored.get(cityId).orElseThrow()), "city mismatch after Codec roundtrip");
        require(restored.findContaining(0, 0).orElseThrow().id().equals(continentId),
                "territory containment lost after Codec roundtrip");
        restored.put(continent.with(d -> d.name("Renamed Europa")));
        require(restored.get(continentId).orElseThrow().name().equals("Renamed Europa"),
                "rename must retain stable group identity");
        require(restored.get(cityId).orElseThrow().parentId().equals(continentId),
                "rename must retain child membership");
    }

    private static Node nodeRoundtrip() {
        BlockPos position = new BlockPos(12345, -28, -6789);
        BlockPos firstConnection = new BlockPos(12346, -28, -6789);
        BlockPos secondConnection = new BlockPos(12347, -28, -6789);
        Node source = new Node(position.asLong(), 0.625F, NodeType.CHARTING_PREVIEW);
        UUID owner = UUID.randomUUID();
        PathGraph graph = new PathGraph();
        graph.createConnectedPath(
                List.of(
                        new Node.NodeData(position, 0.625F, NodeType.CHARTING_PREVIEW),
                        new Node.NodeData(firstConnection, 0.8F, NodeType.TELEPORT),
                        new Node.NodeData(secondConnection, 0.8F, NodeType.TELEPORT)),
                owner);
        CompoundTag tag = PathNetwork.TYPE.codec().save(graph, new CompoundTag());
        PathGraph copy = new PathGraph();
        PathNetwork.TYPE.codec().load(copy, tag);
        Node restored = copy.node(position.asLong()).orElseThrow();
        require(restored.getQuality() == 0.625F, "physical sample changed");
        require(restored.getType() == NodeType.CHARTING_PREVIEW, "node type palette changed");
        require(restored.getConnectedNodes().contains(firstConnection.asLong()), "connection lost");
        require(copy.findPath(restored.getPos(), secondConnection.asLong()).size() == 3, "route lost");
        for (Node sample : copy.nodes())
            require(
                    owner.equals(copy.records()
                            .get(sample.getPos(), PathNetwork.OWNER)
                            .orElseThrow()),
                    "owner palette lost");
        return restored;
    }

    private static DestinationMetadata destinationRoundtrip() {
        UUID owner = UUID.fromString("12345678-1234-5678-9abc-def012345678");
        UUID groupId = UUID.fromString("87654321-4321-8765-cba9-876543210fed");
        BlockPos sign = new BlockPos(120, 65, -42);
        BlockPos directTarget = new BlockPos(144, 72, -18);
        DestinationMetadata source = new DestinationMetadata(
                sign.asLong(),
                owner,
                new DestinationSettings(
                        DestinationLinkType.PRIVATE,
                        "Home",
                        DestinationIcon.PORTAL,
                        new DestinationSettings.GroupRef(groupId, "Northern Path"),
                        directTarget));

        CompoundTag tag = source.toNbt();
        require("via_romana:private".equals(tag.getString("linkType")), "link type was not stored as a namespaced key");
        require("via_romana:portal".equals(tag.getString("icon")), "icon was not stored as a namespaced key");
        require(tag.contains("group") && tag.contains("directTarget"), "typed destination fields were not persisted");
        require(
                !tag.contains("extensions") && !tag.contains("teleportPos"),
                "destination retained duplicate or generic state");
        DestinationMetadata restored = DestinationMetadata.fromNbt(tag);
        require(source.equals(restored), "destination fields changed after roundtrip");
        DestinationMetadata minimal = new DestinationMetadata(
                sign.asLong(),
                null,
                new DestinationSettings(
                        DestinationLinkType.DESTINATION, "Public", DestinationIcon.SIGNPOST, null, null));
        require(minimal.equals(DestinationMetadata.fromNbt(minimal.toNbt())), "absent optional fields changed");
        return restored;
    }

    private static void legacyRootFixtures(Node node, DestinationMetadata destination) throws Exception {
        var codec = PathNetwork.TYPE.persistenceCodec();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        NbtIo.write(destination.toNbt(), new DataOutputStream(output));
        byte[] named = output.toByteArray();
        byte[] nameless = Arrays.copyOfRange(named, 2, named.length);
        nameless[0] = named[0];
        for (byte[] root : List.of(named, nameless)) {
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            CompoundTag fixture = new CompoundTag();
            try {
                buffer.writeVarInt(1);
                buffer.writeUUID(UUID.randomUUID());
                Node.CODEC.write(buffer, List.of(node));
                buffer.writeVarInt(0);
                buffer.writeVarInt(1);
                buffer.writeUtf(PathNetwork.DESTINATION.id());
                buffer.writeBoolean(false);
                buffer.writeVarInt(1);
                buffer.writeVarInt(0);
                buffer.writeByteArray(root);
                byte[] bytes = new byte[buffer.readableBytes()];
                buffer.readBytes(bytes);
                fixture.putByteArray("graph", bytes);
            } finally {
                buffer.release();
            }
            PathGraph graph = codec.parse(NbtOps.INSTANCE, fixture).result().orElseThrow();
            require(graph.available() && graph.getDestination(node.getPos()).orElseThrow().equals(destination),
                    "legacy root lost private owner, sign, group or direct target");
            CompoundTag saved = (CompoundTag) codec.encodeStart(NbtOps.INSTANCE, graph).result().orElseThrow();
            require(NbtCompat.getInt(saved, "graph_version", 0) == 1, "missing version");
            byte[] bytes = saved.getByteArray("graph");
            require(Arrays.equals(named, Arrays.copyOfRange(bytes, bytes.length - named.length, bytes.length)),
                    "save did not use stable named NBT");
            saved.putByteArray("graph", Arrays.copyOf(bytes, bytes.length + 1));
            preservedFailure(saved);
        }
        preservedFailure(new CompoundTag());
        CompoundTag unknown = new CompoundTag();
        unknown.putInt("graph_version", 99);
        unknown.putByteArray("graph", new byte[] {0});
        preservedFailure(unknown);
        unknown.remove("graph_version");
        require(codec.parse(NbtOps.INSTANCE, unknown).result().orElseThrow().available(), "valid empty graph disabled");
    }

    private static void preservedFailure(CompoundTag raw) {
        var codec = PathNetwork.TYPE.persistenceCodec();
        PathGraph failed = codec.parse(NbtOps.INSTANCE, raw).result().orElseThrow();
        require(!failed.available(), "corrupt attachment treated as empty");
        require(raw.equals(codec.encodeStart(NbtOps.INSTANCE, failed).result().orElseThrow()), "corrupt data replaced");
    }

    private static void codecRoundtrip(Node node, DestinationMetadata destination) {
        PathGraph graph = new PathGraph();
        graph.connectPath(List.of((Node) node.detached()), ignored -> java.util.Map.of());
        require(graph.setDestination(node.getPos(), destination), "could not attach destination metadata to graph");

        var encoded = PathNetwork.TYPE
                .persistenceCodec()
                .encodeStart(NbtOps.INSTANCE, graph)
                .result()
                .orElseThrow();
        PathGraph restored = PathNetwork.TYPE
                .persistenceCodec()
                .parse(NbtOps.INSTANCE, encoded)
                .result()
                .orElseThrow();
        Node restoredNode = restored.node(node.getPos()).orElseThrow();
        DestinationMetadata restoredDestination =
                restored.getDestination(node.getPos()).orElseThrow();

        require(restoredNode.getType() == NodeType.CHARTING_PREVIEW, "codec lost node type");
        require(
                Float.floatToIntBits(restoredNode.getQuality()) == Float.floatToIntBits(0.625F),
                "codec lost node quality");
        require(
                DestinationLinkType.PRIVATE == restoredDestination.settings().linkType(),
                "codec lost destination link type");
        require(DestinationIcon.PORTAL == restoredDestination.settings().icon(), "codec lost destination icon");
        require(restoredDestination.settings().group() != null, "codec lost group extension");
        require(restoredDestination.settings().directTarget() != null, "codec lost direct target extension");
        require(
                restored.getNodeBySignPos(BlockPos.of(destination.signPos())).isPresent(),
                "sign index missing after load");
        UUID group = destination.settings().group().id();
        require(
                restored.records()
                        .indexed(PathNetwork.DESTINATION, PathNetwork.GROUP, group)
                        .contains(node.getPos()),
                "group index missing after load");
    }

    private static void pathGraphMutations() {
        PathGraph graph = new PathGraph();
        BlockPos first = new BlockPos(0, 64, 0);
        BlockPos middle = new BlockPos(4, 64, 0);
        BlockPos last = new BlockPos(8, 64, 0);
        UUID originalOwner = UUID.randomUUID();
        UUID nextOwner = UUID.randomUUID();
        graph.createConnectedPath(
                List.of(
                        new Node.NodeData(first, 1, NodeType.TELEPORT),
                        new Node.NodeData(middle, 1, NodeType.TELEPORT),
                        new Node.NodeData(last, 1, NodeType.TELEPORT)),
                originalOwner);
        require(graph.claimNodes(nextOwner, false) == 0, "claim overwrote owned nodes without permission");
        require(graph.claimNodes(nextOwner, true) == 3, "claim did not update all owner records");
        require(
                graph.records()
                        .get(last.asLong(), PathNetwork.OWNER)
                        .orElseThrow()
                        .equals(nextOwner),
                "claim missed owner record");

        UUID oldGroup = UUID.randomUUID();
        UUID newGroup = UUID.randomUUID();
        var destination = new DestinationMetadata(
                first.above().asLong(),
                null,
                new DestinationSettings(
                        DestinationLinkType.DESTINATION,
                        "First",
                        DestinationIcon.SIGNPOST,
                        new DestinationSettings.GroupRef(oldGroup, "Old Path"),
                        null));
        require(graph.setDestination(first.asLong(), destination), "could not set path destination");
        require(!graph.setDestination(last.asLong(), destination), "duplicate sign was accepted");
        require(graph.records().indexed(PathNetwork.DESTINATION, PathNetwork.GROUP, oldGroup)
                .contains(first.asLong()), "group membership was not indexed");
        graph.setDestination(first.asLong(), new DestinationMetadata(destination.signPos(), destination.privateOwner(),
                destination.settings().withGroup(new DestinationSettings.GroupRef(newGroup, "New Path"))));
        require(graph.records().indexed(PathNetwork.DESTINATION, PathNetwork.GROUP, oldGroup).isEmpty()
                        && graph.records().indexed(PathNetwork.DESTINATION, PathNetwork.GROUP, newGroup)
                                .contains(first.asLong()),
                "destination reassignment left stale group membership");

        var scope = graph.getOrDiscoverNetwork(graph.node(first.asLong()).orElseThrow());
        graph.remove(middle.asLong());
        require(graph.getRootScopes().size() == 2, "inherited removal did not split path scopes");
        require(
                graph.getRootScopes().stream().noneMatch(current -> current == scope),
                "inherited mutation retained a stale scope view");
    }

    private static void addonRecordsSurviveDestinationEdits() {
        var visitors = PathNetwork.DEFINITION.register(
                new net.rasanovum.nexus.RecordType<>(
                        "test:visitor", net.rasanovum.nexus.minecraft.BufferCodec.UUID, true, false, false),
                node -> true);
        PathGraph graph = new PathGraph();
        BlockPos node = new BlockPos(30, 64, 30);
        UUID visitor = UUID.randomUUID();
        graph.createConnectedPath(
                List.of(
                        new Node.NodeData(node, 1, NodeType.TELEPORT),
                        new Node.NodeData(node.east(), 1, NodeType.TELEPORT)),
                visitor);
        graph.setRecord(node.asLong(), visitors, visitor);
        var settings = new DestinationSettings(
                DestinationLinkType.DESTINATION,
                "Before",
                DestinationIcon.SIGNPOST,
                new DestinationSettings.GroupRef(UUID.randomUUID(), "Old"),
                null);
        graph.setDestination(node.asLong(), new DestinationMetadata(node.above().asLong(), null, settings));
        graph.setDestination(
                node.asLong(), new DestinationMetadata(node.above().asLong(), null, settings.withName("After")));
        graph.setDestination(node.asLong(), new DestinationMetadata(node.above().asLong(), null,
                settings.withGroup(new DestinationSettings.GroupRef(UUID.randomUUID(), "New"))));
        require(
                graph.records().get(node.asLong(), visitors).orElseThrow().equals(visitor),
                "destination edit replaced addon state");
        graph.setRecord(node.asLong(), PathNetwork.DESTINATION, null);
        require(
                graph.records().get(node.asLong(), visitors).orElseThrow().equals(visitor),
                "unlink removed node-owned addon state");
        graph.setDestination(node.asLong(), new DestinationMetadata(node.above().asLong(), null, settings));
        var codec = PathNetwork.TYPE.codec();
        PathGraph restored = new PathGraph();
        codec.load(restored, codec.save(graph, new CompoundTag()));
        require(
                restored.records().get(node.asLong(), visitors).orElseThrow().equals(visitor),
                "save lost server-only addon state");
        PathGraph client = new PathGraph();
        client.apply(true, List.of(), codec.snapshots(graph, true));
        require(client.getDestination(node.asLong()).isPresent(), "sync lost destination");
        require(client.records().get(node.asLong(), visitors).isEmpty(), "server-only addon state reached client");
        restored.remove(node.asLong());
        require(restored.records().get(node.asLong(), visitors).isEmpty(), "node removal retained addon state");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
