package net.rasanovum.viaromana.api.travel;

import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.rasanovum.viaromana.api.travel.RouteApi.RoutePlan;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.ScopeNetwork;
import org.jetbrains.annotations.Nullable;

public final class TravelApi {
    private TravelApi() {}

    public record TravelContext(
            ServerPlayer player,
            ServerLevel level,
            PathGraph graph,
            @Nullable BlockPos sourceSignPos,
            Node sourceNode,
            Node targetNode,
            ScopeNetwork network,
            RoutePlan route,
            @Nullable TravelExecutor executor) {
        public TravelContext withExecutor(TravelExecutor executor) {
            return new TravelContext(
                    player, level, graph, sourceSignPos, sourceNode, targetNode, network, route, executor);
        }
    }

    /** Collect companions synchronously before any member of the party moves. */
    @FunctionalInterface
    public interface CompanionProvider {
        void collect(ServerPlayer traveler, Entity entity, Consumer<Entity> companions);
    }

    public interface TravelRule {
        default TravelDecision validate(TravelContext context) {
            return TravelDecision.allow();
        }

        default void onStarted(TravelContext context, TravelStartResult result) {}

        default void onCompleted(TravelContext context) {}

        default void onCanceled(TravelContext context, TravelCancelReason reason) {}
    }

    public record TravelDecision(boolean allowed, @Nullable Component message) {
        public static TravelDecision allow() {
            return new TravelDecision(true, null);
        }

        public static TravelDecision deny(Component message) {
            return new TravelDecision(false, message);
        }
    }

    public interface TravelExecutor {
        ResourceLocation id();

        default int priority() {
            return 0;
        }

        /** Physical travel is exempt from the core XP fare. */
        default boolean physicalTravel() {
            return false;
        }

        boolean canExecute(TravelContext context);

        TravelStartResult start(TravelContext context, TravelLifecycle lifecycle);
    }

    public record TravelStartResult(
            boolean wasStarted,
            boolean wasCompleted,
            @Nullable Component message) {
        public static TravelStartResult started() {
            return new TravelStartResult(true, false, null);
        }

        public static TravelStartResult completed() {
            return new TravelStartResult(true, true, null);
        }

        public static TravelStartResult failed(Component message) {
            return new TravelStartResult(false, false, message);
        }
    }

    public interface TravelLifecycle {
        /** Commit the fare at the first stop even if the remaining journey can still be cancelled. */
        default void commitPayment() {}

        void complete();

        void cancel(TravelCancelReason reason);
    }

    public enum TravelCancelReason {
        INTERRUPTED,
        PLAYER_DIED,
        PLAYER_DISCONNECTED,
        EXECUTOR_FAILED
    }
}
