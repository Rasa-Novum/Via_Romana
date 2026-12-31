package net.rasanovum.viaromana.api.charting;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.path.KeyedRegistry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.rasanovum.nexus.RecordUpdate;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.PathGraph;

public final class ChartingApi {
    private static final KeyedRegistry<Rule> RULES = new KeyedRegistry<>("charting rule", Rule::id);
    private static List<Rule> orderedRules = List.of();

    public interface Rule {
        ResourceLocation id();

        default int priority() {
            return 0;
        }
        /** Additional surfaces still require the usual edit permissions and server checks. */
        default boolean supportsSurface(Level level, BlockPos pos) {
            return false;
        }

        default Component preview(Level level, PathGraph graph, List<NodeData> nodes) {
            return null;
        }

        default void observe(ServerLevel level, ServerPlayer player, List<NodeData> nodes) {}

        default Decision prepare(ServerLevel level, ServerPlayer player, PathGraph graph, List<NodeData> nodes) {
            return Decision.allow();
        }

        default void clearClient() {}

        default void clearPlayer(ServerPlayer player) {}
    }

    public record Decision(Component rejection, List<RecordUpdate<?>> records) {
        public Decision {
            records = List.copyOf(records);
        }

        public static Decision allow() {
            return new Decision(null, List.of());
        }

        public static Decision deny(Component reason) {
            return new Decision(Objects.requireNonNull(reason), List.of());
        }
    }

    public static void register(Rule rule) {
        RULES.register(rule);
        orderedRules = RULES.ordered(Comparator.comparingInt(Rule::priority).reversed());
    }

    public static boolean hasRules() { return !orderedRules.isEmpty(); }

    public static boolean supportsSurface(Level level, BlockPos pos) {
        return orderedRules.stream().anyMatch(rule -> rule.supportsSurface(level, pos));
    }

    public static Component preview(Level level, PathGraph graph, List<NodeData> nodes) {
        List<NodeData> snapshot = List.copyOf(nodes);
        for (Rule rule : orderedRules) {
            Component reason = rule.preview(level, graph, snapshot);
            if (reason != null) {
                return reason;
            }
        }
        return null;
    }

    public static void observe(ServerLevel level, ServerPlayer player, List<NodeData> nodes) {
        List<NodeData> snapshot = List.copyOf(nodes);
        orderedRules.forEach(rule -> rule.observe(level, player, snapshot));
    }

    public static Decision prepare(ServerLevel level, ServerPlayer player, PathGraph graph, List<NodeData> nodes) {
        List<RecordUpdate<?>> records = new ArrayList<>();
        List<NodeData> snapshot = List.copyOf(nodes);
        for (Rule rule : orderedRules) {
            Decision decision = rule.prepare(level, player, graph, snapshot);
            if (decision.rejection() != null) {
                return Decision.deny(decision.rejection());
            }
            records.addAll(decision.records());
        }
        return new Decision(null, records);
    }

    public static void clearClient() {
        orderedRules.forEach(Rule::clearClient);
    }

    public static void clearPlayer(ServerPlayer player) {
        orderedRules.forEach(rule -> rule.clearPlayer(player));
    }

    private ChartingApi() {}
}
