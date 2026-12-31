import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.nexus.*;
import net.rasanovum.nexus.minecraft.*;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.charting.ChartingApi;
import net.rasanovum.viaromana.api.client.MapStyleApi;
import net.rasanovum.viaromana.api.client.travel.DestinationPicker;
import net.rasanovum.viaromana.api.client.travel.DestinationPickerContext;
import net.rasanovum.viaromana.addons.builtin.destination.teleportmap.TeleportMapDestinationPicker;
import net.rasanovum.viaromana.client.ClientAddonRegistry;
import net.rasanovum.viaromana.path.*;

public final class AddonApiTest {
    private static final BufferCodec<String> TEXT = new BufferCodec<>((buffer, value) -> buffer.writeUtf(value),
            buffer -> buffer.readUtf());

    public static void run() {
        atomicRecords();
        missingAddon();
        recordColumns();
        ruleComposition();
        keyedRegistrations();
        pickerPrefetch();
        System.out.println(
                "AddonApiTest passed: atomic publication/rollback, missing-addon fallback, policy priority and canonical map edges");
    }

    private static void pickerPrefetch() {
        record CustomPicker(ResourceLocation id) implements DestinationPicker {
            public void open(DestinationPickerContext context) {}
        }
        var map = new TeleportMapDestinationPicker();
        ClientAddonRegistry.registerDestinationPicker(map);
        require(ClientAddonRegistry.onlyTeleportMapPicker(), "built-in map should prefetch");
        ClientAddonRegistry.registerDestinationPicker(new CustomPicker(map.id()));
        require(!ClientAddonRegistry.onlyTeleportMapPicker(), "replacement picker inherited map prefetch");
        ClientAddonRegistry.registerDestinationPicker(map);
        ClientAddonRegistry.registerDestinationPicker(new CustomPicker(RegistryCompat.getLocation("test:picker")));
        require(!ClientAddonRegistry.onlyTeleportMapPicker(), "picker selection must wait for destination discovery");
    }

    private static void recordColumns() {
        var definition = new NetworkDefinition<Node>("test:columns", node -> true);
        Map<RecordType<?>, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < 5; i++) {
            var type = definition.register(new RecordType<>("test:column_" + i, TEXT, true, true, i % 2 == 0), node -> true);
            values.put(type, "value_" + i);
        }
        NetworkGraph<Node> source = new NetworkGraph<>(definition);
        source.connectPath(List.of(node(1), node(2)), node -> values);
        NetworkCodec<Node> codec = new NetworkCodec<>(definition, Node.CODEC);
        NetworkGraph<Node> copy = new NetworkGraph<>(definition);
        codec.load(copy, codec.save(source, new CompoundTag()));
        var restored = codec.snapshots(copy, true).get(0).nodes();
        require(restored.size() == 2 && restored.stream().allMatch(entry -> entry.records().equals(values)),
                "multiple paletted and unpaletted columns must survive row assembly");
    }

    private static Node node(int x) {
        return new Node(new BlockPos(x, 64, 0).asLong(), 1);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void atomicRecords() {
        var definition = new NetworkDefinition<Node>("test:atomic", node -> true);
        var unique = new RecordType.Index<String, String>("unique", true, value -> value);
        var type = definition.register(new RecordType<>("test:record", TEXT, true, true, false, unique), node -> true);
        var graph = new NetworkGraph<>(definition);
        Node a = node(1), b = node(2), c = node(3);
        graph.connectPath(List.of(a, b), node -> Map.of());
        graph.setRecord(a.getPos(), type, "a");
        graph.setRecord(b.getPos(), type, "b");
        AtomicInteger changes = new AtomicInteger();
        graph.onChange(change -> {
            changes.incrementAndGet();
            require(
                    graph.records().get(c.getPos(), type).orElseThrow().equals("c"),
                    "records visible before notification");
        });
        graph.connectPath(
                List.of(b, c),
                node -> (Node) node.detached(),
                node -> Map.of(),
                List.of(new RecordUpdate<>(type, Map.of(a.getPos(), "b", b.getPos(), "a", c.getPos(), "c"))));
        require(changes.get() == 1, "one publication for topology and record swap");
        require(graph.records().get(a.getPos(), type).orElseThrow().equals("b"), "unique records can swap");
        Node d = node(4);
        try {
            graph.connectPath(
                    List.of(c, d),
                    node -> (Node) node.detached(),
                    node -> Map.of(),
                    List.of(new RecordUpdate<>(type, Map.of(d.getPos(), "b"))));
            throw new AssertionError("expected unique index rejection");
        } catch (IllegalArgumentException expected) {
        }
        require(graph.node(d.getPos()).isEmpty(), "failed transaction removes new nodes");
        require(!graph.node(c.getPos()).orElseThrow().getConnectedNodes().contains(d.getPos()), "failed edge removed");
        require(changes.get() == 1, "failed transaction publishes nothing");
        require(graph.records().get(a.getPos(), type).orElseThrow().equals("b"), "existing records preserved");
        try {
            graph.connectPath(
                    List.of(a, c),
                    node -> (Node) node.detached(),
                    node -> Map.of(),
                    List.of(
                            new RecordUpdate<>(type, Map.of(a.getPos(), "updated")),
                            new RecordUpdate<>(type, Map.of(b.getPos(), "conflict"))));
            throw new AssertionError("expected conflicting providers rejection");
        } catch (IllegalArgumentException expected) {
        }
        require(
                !graph.node(a.getPos()).orElseThrow().getConnectedNodes().contains(c.getPos()),
                "existing-node edge rolled back");
        require(graph.records().get(a.getPos(), type).orElseThrow().equals("b"), "no partial provider update");
    }

    private static void missingAddon() {
        var writer = new NetworkDefinition<Node>("test:fallback", node -> true);
        var raw = writer.register(new RecordType<>("test:missing_raw", TEXT, true, true, false), node -> true);
        var palette = writer.register(new RecordType<>("test:missing_palette", TEXT, true, true, true), node -> true);
        var known = writer.register(new RecordType<>("test:known", TEXT, true, true, false), node -> true);
        var source = new NetworkGraph<>(writer);
        source.connectPath(List.of(node(5), node(6)), node -> Map.of(raw, "raw", palette, "shared", known, "keep"));
        var reader = new NetworkDefinition<Node>("test:fallback", node -> true);
        reader.register(known, node -> true);
        var copy = new NetworkGraph<>(reader);
        CompoundTag saved = new NetworkCodec<>(writer, Node.CODEC).save(source, new CompoundTag());
        new NetworkCodec<>(reader, Node.CODEC).load(copy, saved);
        require(
                copy.nodes().size() == 2
                        && copy.findPath(node(5).getPos(), node(6).getPos()).size() == 2,
                "unknown records do not lose topology");
        require(
                copy.records().get(node(5).getPos(), known).orElseThrow().equals("keep"),
                "columns remain aligned after unknown records");
        require(copy.records().get(node(5).getPos(), raw).isEmpty(), "missing addon has no optional record");
        var reread = new NetworkGraph<>(writer);
        new NetworkCodec<>(writer, Node.CODEC)
                .load(reread, new NetworkCodec<>(reader, Node.CODEC).save(copy, new CompoundTag()));
        require(reread.records().get(node(5).getPos(), palette).isEmpty(), "no migration or opaque retention on save");
        require(
                DestinationIcon.byKey(RegistryCompat.getLocation("missing:icon"))
                        .equals(DestinationIcon.SIGNPOST),
                "unknown icon is signpost");
    }

    private static void keyedRegistrations() {
        ResourceLocation id = RegistryCompat.getLocation("test:custom_node");
        NodeType first = NodeType.register(id, false, true);
        require(first == NodeType.register(id, true, false), "node duplicate replaced the registered instance");
        require(first == NodeType.byKey(id), "node lookup lost the registered instance");
        require(NodeType.byKey(RegistryCompat.getLocation("test:missing_node")) == NodeType.TELEPORT,
                "unknown node fallback changed");

        ResourceLocation linkId = RegistryCompat.getLocation("test:custom_link");
        DestinationLinkType link = DestinationLinkType.register(
                linkId, "custom", true, true, false, (metadata, owner) -> true);
        require(link == DestinationLinkType.register(
                linkId, "changed", false, false, true, (metadata, owner) -> false),
                "link duplicate replaced the registered instance");
        require(DestinationLinkType.byKey(linkId) == link && DestinationLinkType.values().contains(link),
                "link lookup or enumeration changed");
        require(DestinationLinkType.byKey(RegistryCompat.getLocation("test:missing_link")) == DestinationLinkType.NONE,
                "unknown link fallback changed");

        record Entry(ResourceLocation id, int priority) {}
        var registry = new KeyedRegistry<Entry>("test entry", Entry::id);
        Entry b = new Entry(RegistryCompat.getLocation("test:b"), 1);
        Entry a = new Entry(RegistryCompat.getLocation("test:a"), 1);
        registry.register(b);
        registry.register(a);
        List<Entry> snapshot = registry.snapshot();
        require(snapshot.equals(List.of(b, a)), "snapshot lost insertion order");
        require(registry.ordered(Comparator.comparingInt(Entry::priority)).equals(List.of(a, b)),
                "ordered snapshot lost ID tie break");
        try {
            registry.register(a);
            throw new AssertionError("duplicate was not rejected");
        } catch (IllegalArgumentException expected) {
        }
        Entry replacement = new Entry(b.id(), 2);
        registry.replace(replacement);
        require(registry.get(b.id()) == replacement && registry.snapshot().equals(List.of(replacement, a)),
                "replacement changed insertion order");
        require(snapshot.equals(List.of(b, a)), "earlier snapshot changed");
    }

    private static void ruleComposition() {
        List<String> calls = new ArrayList<>();
        for (String name : List.of("later", "first")) {
            ChartingApi.register(new ChartingApi.Rule() {
                public ResourceLocation id() {
                    return RegistryCompat.getLocation("test:" + name);
                }

                public int priority() {
                    return name.equals("first") ? 10 : 0;
                }

                public ChartingApi.Decision prepare(ServerLevel level, ServerPlayer player, PathGraph graph, List<Node.NodeData> nodes) {
                    calls.add(name);
                    try {
                        nodes.clear();
                        throw new AssertionError("mutable input");
                    } catch (UnsupportedOperationException expected) {
                    }
                    return name.equals("first")
                            ? ChartingApi.Decision.deny(Component.literal("blocked"))
                            : ChartingApi.Decision.allow();
                }
            });
        }
        var sample = new Node.NodeData(BlockPos.ZERO, 1, NodeType.TELEPORT);
        var result = ChartingApi.prepare(null, null, new PathGraph(), List.of(sample));
        require(
                result.rejection().getString().equals("blocked") && calls.equals(List.of("first")),
                "first denial stops lower priority policies");
        MapStyleApi.register(new MapStyleApi.Provider() {
            public ResourceLocation id() {
                return RegistryCompat.getLocation("test:direction");
            }

            public int priority() {
                return 100;
            }

            public Boolean dashed(PathGraph graph, long a, long b) {
                return a == 2 && b == 5;
            }
        });
        require(MapStyleApi.dashed(new PathGraph(), 5, 2), "style providers receive canonical undirected edge");
    }
}
