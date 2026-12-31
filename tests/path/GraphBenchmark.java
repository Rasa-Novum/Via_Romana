import java.io.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.rasanovum.viaromana.path.*;

/** Same bounded workload for the baseline and extracted graph, in separate JVMs. */
public final class GraphBenchmark {
    private static volatile long checksum;
    private static final UUID OWNER = new UUID(1, 2);
    private static final List<Node.NodeData> SAMPLES = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 20_000; i++) {
            int row = i / 200;
            int column = row % 2 == 0 ? i % 200 : 199 - i % 200;
            SAMPLES.add(new Node.NodeData(new BlockPos(column * 4, 64, row * 4), 0.75F, NodeType.TELEPORT));
        }
        PathGraph graph = makeGraph();
        for (int i = 0; i < 4; i++) {
            measure(graph);
        }
        long[][] times = new long[7][];
        for (int i = 0; i < times.length; i++) times[i] = measure(graph);
        String[] names = { "create_20k", "nearest_50k", "nearby_20k", "routes_20", "save_20k", "load_20k" };
        for (int column = 0; column < names.length; column++) {
            long[] samples = new long[times.length];
            for (int row = 0; row < times.length; row++) samples[row] = times[row][column];
            Arrays.sort(samples);
            System.out.printf(
                    Locale.ROOT, "%s median_ms=%.3f%n", names[column], samples[samples.length / 2] / 1_000_000.0);
        }
        System.out.println("checksum=" + checksum);
    }

    private static PathGraph makeGraph() {
        PathGraph graph = new PathGraph();
        graph.createConnectedPath(SAMPLES, OWNER);
        if (graph.size() != SAMPLES.size()) throw new AssertionError("size");
        return graph;
    }

    private static long[] measure(PathGraph graph) throws Exception {
        long[] times = new long[6];
        long start = System.nanoTime();
        checksum += makeGraph().size();
        times[0] = System.nanoTime() - start;
        start = System.nanoTime();
        for (int i = 0; i < 50_000; i++) {
            BlockPos position = SAMPLES.get(i % SAMPLES.size()).pos();
            checksum += graph.nearest(position.asLong(), 12).orElseThrow().getPos();
        }
        times[1] = System.nanoTime() - start;
        start = System.nanoTime();
        for (int i = 0; i < 20_000; i++)
            checksum += graph.nearby(SAMPLES.get(i).pos().asLong(), 12).size();
        times[2] = System.nanoTime() - start;
        start = System.nanoTime();
        for (int i = 0; i < 20; i++) {
            Node first = graph.node(SAMPLES.get(i * 100).pos().asLong()).orElseThrow();
            Node last = graph.node(SAMPLES.get(i * 100 + 2000).pos().asLong()).orElseThrow();
            int size = graph.findPath(first.getPos(), last.getPos()).size();
            if (size != 2001) throw new AssertionError("route " + size);
            checksum += size;
        }
        times[3] = System.nanoTime() - start;
        start = System.nanoTime();
        CompoundTag data = PathNetwork.TYPE.codec().save(graph, new CompoundTag());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        NbtIo.write(data, new DataOutputStream(output));
        byte[] bytes = output.toByteArray();
        times[4] = System.nanoTime() - start;
        start = System.nanoTime();
        PathGraph loaded = new PathGraph();
        CompoundTag saved = NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes)), NbtAccounter.unlimitedHeap());
        PathNetwork.TYPE.codec().load(loaded, saved);
        if (loaded.size() != SAMPLES.size()) throw new AssertionError("load");
        loaded.getOrDiscoverNetwork(loaded.node(SAMPLES.get(0).pos().asLong()).orElseThrow());
        checksum += loaded.size();
        times[5] = System.nanoTime() - start;
        return times;
    }
}
