package net.rasanovum.viaromana.api.travel;

import java.util.AbstractList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.rasanovum.nexus.PackedPosition;
import net.rasanovum.viaromana.path.Node;

public final class RouteApi {
    private RouteApi() {}

    public record RoutePlan(List<Node> nodes) {
        /** Distance-only queries avoid materializing the node list. */
        public static RoutePlan deferred(double distance, Supplier<List<Node>> resolve) {
            return Double.isFinite(distance) ? new RoutePlan(new DeferredNodes(distance, resolve)) : empty();
        }

        private static final class DeferredNodes extends AbstractList<Node> {
            private final double distance;
            private final Supplier<List<Node>> resolve;
            private List<Node> path;

            DeferredNodes(double distance, Supplier<List<Node>> resolve) {
                this.distance = distance;
                this.resolve = resolve;
            }

            private List<Node> path() {
                if (path == null) path = resolve.get();
                return path;
            }

            @Override public boolean isEmpty() { return false; }
            @Override public int size() { return path().size(); }
            @Override public Node get(int index) { return path().get(index); }
        }

        public static RoutePlan empty() {
            return new RoutePlan(List.of());
        }

        public List<BlockPos> positions() {
            return nodes.stream().map(Node::getBlockPos).toList();
        }

        public boolean isEmpty() {
            return nodes.isEmpty();
        }

        public double distance() {
            if (nodes instanceof DeferredNodes deferred) return deferred.distance;
            if (nodes.size() < 2) return 0.0D;

            double distance = 0.0D;
            for (int i = 1; i < nodes.size(); i++) {
                distance += Math.sqrt(PackedPosition.distanceSquared(nodes.get(i - 1).getPos(), nodes.get(i).getPos()));
            }
            return distance;
        }
    }

    @FunctionalInterface
    public interface RouteResolver {
        RoutePlan resolve();
    }
}
