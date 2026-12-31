package net.rasanovum.viaromana.map;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.rasanovum.cartography.util.PerformanceEvent;
import net.rasanovum.viaromana.client.map.MapNodeInfo;

public final class PathRasterizer {
    private static final int MAX_REVERSE_SCAN = 16;

    private PathRasterizer() {}

    /** Anchor the dash phase to graph distance so camera and reveal changes cannot shift it. */
    public static Map<BlockPos, Double> dashDistances(Map<BlockPos, Set<BlockPos>> dashes) {
        if (dashes.isEmpty()) return Map.of();
        Map<BlockPos, Double> distances = new HashMap<>();
        Queue<BlockPos> pending = new ArrayDeque<>();
        for (BlockPos root : dashes.keySet().stream().sorted().toList()) {
            if (distances.containsKey(root)) continue;
            distances.put(root, 0.0);
            pending.add(root);
            while (!pending.isEmpty()) {
                BlockPos pos = pending.remove();
                for (BlockPos next : dashes.get(pos).stream().sorted().toList()) {
                    if (distances.containsKey(next)) continue;
                    double length = Math.hypot((double) next.getX() - pos.getX(), (double) next.getZ() - pos.getZ());
                    distances.put(next, distances.get(pos) + length);
                    pending.add(next);
                }
            }
        }
        return distances;
    }

    public record Segment(BlockPos p1, BlockPos p2) {
        public Segment {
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
            List<Segment> segments = new ArrayList<>(network.size());
            network.forEach((position, info) -> {
                for (BlockPos neighbour : info.connections()) {
                    if (position.compareTo(neighbour) > 0) {
                        MapNodeInfo other = network.get(neighbour);
                        if (other != null && other.connections().size() <= MAX_REVERSE_SCAN
                                && other.connections().contains(position)) {
                            continue;
                        }
                    }
                    segments.add(new Segment(position, neighbour));
                }
            });
            return sortedUnique(segments);
        }
    }

    public static List<Segment> sortedUnique(List<Segment> segments) {
        segments.sort(Comparator.comparing(Segment::p1).thenComparing(Segment::p2));
        int unique = 0;
        for (Segment segment : segments) {
            if (unique == 0 || !segment.equals(segments.get(unique - 1))) segments.set(unique++, segment);
        }
        return List.copyOf(segments.subList(0, unique));
    }
}
