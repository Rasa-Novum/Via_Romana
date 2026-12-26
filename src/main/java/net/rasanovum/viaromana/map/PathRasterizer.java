package net.rasanovum.viaromana.map;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.rasanovum.cartography.util.PerformanceEvent;
import net.rasanovum.viaromana.client.map.MapNodeInfo;

public final class PathRasterizer {
    private PathRasterizer() {}

    /** Anchor the dash phase to graph distance so camera and reveal changes cannot shift it. */
    public static Map<BlockPos, Double> dashDistances(Map<BlockPos, MapNodeInfo> network) {
        Map<BlockPos, Double> distances = new HashMap<>();
        for (BlockPos root : network.keySet().stream().sorted().toList()) {
            if (network.get(root).dashedConnections().isEmpty() || distances.containsKey(root)) {
                continue;
            }
            Queue<BlockPos> pending = new ArrayDeque<>();
            distances.put(root, 0.0);
            pending.add(root);
            while (!pending.isEmpty()) {
                BlockPos pos = pending.remove();
                for (BlockPos next :
                        network.get(pos).dashedConnections().stream().sorted().toList()) {
                    MapNodeInfo node = network.get(next);
                    if (node != null && !distances.containsKey(next)) {
                        distances.put(
                                next,
                                distances.get(pos)
                                        + Math.hypot(
                                                (double) next.getX() - pos.getX(), (double) next.getZ() - pos.getZ()));
                        pending.add(next);
                    }
                }
            }
        }
        return distances;
    }

    public record Segment(BlockPos p1, BlockPos p2) {
        public Segment {
            // Order endpoints so the same undirected edge hashes equally in either direction.
            if (p1.compareTo(p2) > 0) {
                BlockPos swap = p1;
                p1 = p2;
                p2 = swap;
            }
        }
    }

    public static List<Segment> buildStableSegments(Map<BlockPos, MapNodeInfo> network) {
        try (PerformanceEvent event = PerformanceEvent.start("map.path preparation")) {
            if (network == null || network.isEmpty()) return List.of();
            Set<Segment> segments = new HashSet<>();
            network.forEach((position, info) -> {
                for (BlockPos neighbour : info.connections()) {
                    segments.add(new Segment(position, neighbour));
                }
            });
            return segments.stream()
                    .sorted(Comparator.comparing(Segment::p1).thenComparing(Segment::p2))
                    .toList();
        }
    }

    public static void calculateWaveIndices(
            Map<BlockPos, MapNodeInfo> network, BlockPos sourcePos, Map<BlockPos, Integer> waveIndices) {
        Queue<BlockPos> queue = new ArrayDeque<>();
        if (sourcePos != null && network.containsKey(sourcePos)) {
            queue.add(sourcePos);
            waveIndices.put(sourcePos, 0);
        }

        while (!queue.isEmpty()) {
            BlockPos current = queue.poll();
            int wave = waveIndices.get(current);
            MapNodeInfo info = network.get(current);
            if (info != null) {
                for (BlockPos neighbor : info.connections()) {
                    if (!waveIndices.containsKey(neighbor)) {
                        waveIndices.put(neighbor, wave + 1);
                        queue.add(neighbor);
                    }
                }
            }
        }
    }
}
