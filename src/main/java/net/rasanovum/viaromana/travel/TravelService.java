package net.rasanovum.viaromana.travel;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.cartography.util.PerformanceEvent;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.ViaRomanaConfig.TravelMode;
import net.rasanovum.viaromana.ViaRomanaPermissions;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationContext;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationFilter;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationPresentationPayload;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationRequestContext;
import net.rasanovum.viaromana.api.travel.RouteApi.RoutePlan;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelCancelReason;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelContext;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelDecision;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelExecutor;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelLifecycle;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelRule;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelStartResult;
import net.rasanovum.viaromana.core.LinkHandler;
import net.rasanovum.viaromana.init.ContentInit;
import net.rasanovum.viaromana.network.ServerRequestValidator;
import net.rasanovum.viaromana.network.packets.DestinationResponseS2C;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.path.ScopeNetwork;
import net.rasanovum.viaromana.travel.cost.TravelCost;
import net.rasanovum.viaromana.util.EffectUtils;
import net.rasanovum.viaromana.util.PathUtils;

public final class TravelService {
    private TravelService() {}

    public static boolean canTeleport(Player player) {
        return ViaRomanaConfig.travel_mode == TravelMode.TELEPORT
                && ViaRomanaPermissions.has(player, ViaRomanaPermissions.TELEPORT);
    }

    public static boolean canImmersiveTravel() {
        return ViaRomanaConfig.travel_mode != TravelMode.NONE;
    }

    static boolean usesAutoWalk(boolean autoWalkRequested) {
        return autoWalkRequested || ViaRomanaConfig.travel_mode == TravelMode.IMMERSIVE;
    }

    public static boolean canRequestTravel(Player player, boolean autoWalkRequested) {
        return usesAutoWalk(autoWalkRequested) ? canImmersiveTravel() : canTeleport(player);
    }

    public static void handleDestinationRequest(ServerPlayer player, BlockPos sourceSignPos, boolean autoWalkRequested) {
        ServerLevel level = EntityCompat.getPlayerServerLevel(player);
        if (!player.isAlive() || PathUtils.isInvalidDimension(level)
                || !ServerRequestValidator.allowDestinationRequest(player)) return;
        PathGraph graph = PathNetwork.TYPE.server(level);

        try (PerformanceEvent event = PerformanceEvent.start("map.destination response")) {
            resolveSourceNode(level, graph, player, sourceSignPos)
                    .ifPresent(node -> sendDestinationResponse(player, level, graph, sourceSignPos, node, autoWalkRequested));
        }
    }

    private static void sendDestinationResponse(
            ServerPlayer player, ServerLevel level, PathGraph graph, BlockPos sourceSignPos, Node sourceNode,
            boolean autoWalkRequested) {
        ScopeNetwork network = graph.getOrDiscoverNetwork(sourceNode);
        RouteCache routes = new RouteCache(true);
        List<DestinationFilter> filters = TravelRegistry.destinationFilters();
        List<DestinationContext> destinations = new ArrayList<>();
        Map<DestinationContext, DestinationMetadata> authorized = new IdentityHashMap<>();
        for (long position : network.nodes()) {
            DestinationMetadata metadata = graph.getDestination(position).orElse(null);
            if (metadata == null) continue;
            Node target = graph.node(position).orElse(null);
            authorizeDestination(player, level, graph, sourceNode, target, metadata, network, routes, filters)
                    .ifPresent(context -> {
                        destinations.add(context);
                        authorized.put(context, metadata);
                    });
        }

        DestinationRequestContext context =
                new DestinationRequestContext(player, level, graph, sourceSignPos, sourceNode, network, destinations);

        if (canRequestTravel(player, autoWalkRequested)) {
            for (var policy : TravelRegistry.destinationSelectionPolicies()) {
                Optional<Node> selected = policy.selectDestination(context);
                if (selected.isPresent()) {
                    requestTravel(player, sourceSignPos, selected.get().getBlockPos(), autoWalkRequested);
                    return;
                }
            }
        }

        var infos = toDestinationInfos(destinations, authorized);
        for (var packet : DestinationResponseS2C.pages(infos, sourceSignPos, sourceNode.getBlockPos(), network.id())) {
            RosettaNetwork.sendToPlayer(packet, player);
        }
    }

    public static TravelStartResult requestTravel(
            ServerPlayer player, BlockPos sourceSignPos, BlockPos targetPos, boolean autoWalkRequested) {
        if (!canImmersiveTravel()) return fail(player, Component.translatable("message.via_romana.teleport_disabled"));
        ServerLevel level = EntityCompat.getPlayerServerLevel(player);
        if (!player.isAlive() || PathUtils.isInvalidDimension(level)) {
            return fail(player, Component.translatable("message.via_romana.cannot_warp"));
        }
        if (EffectUtils.hasTravellersFatigue(player)) {
            return fail(player, Component.translatable("message.via_romana.has_fatigue"));
        }
        if (TeleportJourneys.isTeleporting(player)) {
            return fail(player, Component.translatable("message.via_romana.cannot_warp_when_warping"));
        }
        PathGraph graph = PathNetwork.TYPE.server(level);

        Node targetNode = graph.node(targetPos.asLong()).orElse(null);
        if (targetNode == null) return fail(player, Component.translatable("message.via_romana.unknown_destination"));

        Node sourceNode = resolveSourceNode(level, graph, player, sourceSignPos).orElse(null);
        if (sourceNode == null) return fail(player, Component.translatable("message.via_romana.unknown_source"));

        var destination = authorizeTarget(player, level, graph, sourceNode, targetNode);
        if (destination.isEmpty()) return fail(player, Component.translatable("message.via_romana.cannot_warp"));

        // Rules need the selected executor to decide whether to charge for physical travel.
        TravelContext baseContext = destination.get().toTravelContext(sourceSignPos);
        TravelExecutor executor = TravelRegistry.selectExecutor(baseContext, autoWalkRequested).orElse(null);
        if (executor == null) return fail(player, Component.translatable("message.via_romana.cannot_warp"));
        if (!executor.physicalTravel() && !canTeleport(player)) {
            return fail(player, Component.translatable("message.via_romana.teleport_permission_denied"));
        }
        return startTravel(baseContext.withExecutor(executor));
    }

    private static TravelStartResult startTravel(TravelContext context) {
        ServerPlayer player = context.player();
        TravelExecutor executor = context.executor();

        List<TravelRule> rules = TravelRegistry.rules();
        for (TravelRule rule : rules) {
            TravelDecision decision = rule.validate(context);
            if (!decision.allowed()) {
                return fail(player, decision.message() != null ? decision.message()
                        : Component.translatable("message.via_romana.cannot_warp"));
            }
        }

        TravelCost cost = TravelCost.quote(context);
        TravelCost.Payment payment = cost.reserve(player);
        if (payment == null) {
            return fail(player, Component.translatable("message.via_romana.not_enough_levels", cost.levels()));
        }
        RuleBackedLifecycle lifecycle = new RuleBackedLifecycle(context, payment, rules);
        try {
            TeleportJourneys.cancel(player, TravelCancelReason.INTERRUPTED);
            TravelStartResult result = executor.start(context, lifecycle);
            if (!result.wasStarted()) {
                cancelFailedTravel(player, lifecycle);
                if (result.message() != null) EntityCompat.displayClientMessage(player, result.message(), true);
            } else {
                lifecycle.start(result);
                if (result.wasCompleted()) lifecycle.complete();
            }
            return result;
        } catch (RuntimeException error) {
            cancelFailedTravel(player, lifecycle);
            ViaRomana.LOGGER.error("Unable to start travel with {}", executor.id(), error);
            return fail(player, Component.translatable("message.via_romana.journey_unavailable"));
        }
    }

    private static void cancelFailedTravel(ServerPlayer player, TravelLifecycle lifecycle) {
        try {
            lifecycle.cancel(TravelCancelReason.EXECUTOR_FAILED);
        } finally {
            TeleportJourneys.cancel(player, TravelCancelReason.EXECUTOR_FAILED);
        }
    }

    static boolean canDepart(TravelContext original, EncounterSelector.Stop stop) {
        if (EffectUtils.hasTravellersFatigue(original.player())) return false;
        PathGraph graph = PathNetwork.TYPE.server(original.level());
        Node source = resolveSourceNode(original.level(), graph, original.player(), original.sourceSignPos()).orElse(null);
        if (source == null || source.getPos() != original.sourceNode().getPos()) return false;
        return authorizedRoute(original, graph, source)
                .filter(route -> stop == null || stop.isOnRoute(route.nodes()))
                .isPresent();
    }

    static boolean canResume(TravelContext original, Node stop) {
        PathGraph graph = PathNetwork.TYPE.server(original.level());
        return graph.node(stop.getPos()).flatMap(source -> authorizedRoute(original, graph, source)).isPresent();
    }

    private static Optional<RoutePlan> authorizedRoute(TravelContext original, PathGraph graph, Node source) {
        if (PathUtils.isInvalidDimension(original.level()) || !canImmersiveTravel()) return Optional.empty();
        if ((original.executor() == null || !original.executor().physicalTravel()) && !canTeleport(original.player())) {
            return Optional.empty();
        }
        Node target = graph.node(original.targetNode().getPos()).orElse(null);
        return authorizeTarget(original.player(), original.level(), graph, source, target).map(DestinationContext::route);
    }

    private static Optional<Node> resolveSourceNode(ServerLevel level, PathGraph graph, ServerPlayer player, BlockPos sourceSignPos) {
        if (sourceSignPos != null) {
            if (!ServerRequestValidator.canInteract(player, sourceSignPos) || !LinkHandler.isSignBlock(level, sourceSignPos)) {
                return Optional.empty();
            }
            return graph.getNodeBySignPos(sourceSignPos);
        }
        if (!ViaRomanaConfig.remote_map_access
                || (!player.getMainHandItem().is(ContentInit.CHARTING_MAP.get())
                && !player.getOffhandItem().is(ContentInit.CHARTING_MAP.get()))) {
            return Optional.empty();
        }
        return graph.nearest(player.blockPosition().asLong(), PathUtils.linkRange());
    }

    private static Optional<DestinationContext> authorizeTarget(
            ServerPlayer player, ServerLevel level, PathGraph graph, Node source, Node target) {
        if (target == null) return Optional.empty();
        return authorizeDestination(player, level, graph, source, target, graph.getDestination(target.getPos()).orElse(null),
                graph.getOrDiscoverNetwork(source), new RouteCache(false), TravelRegistry.destinationFilters());
    }

    private static Optional<DestinationContext> authorizeDestination(ServerPlayer player, ServerLevel level,
            PathGraph graph, Node sourceNode, Node targetNode, DestinationMetadata metadata, ScopeNetwork network,
            RouteCache routeCache, List<DestinationFilter> filters) {
        if (targetNode == null
                || metadata == null
                || targetNode.getPos() == sourceNode.getPos()
                || !targetNode.getType().canTeleport()) {
            return Optional.empty();
        }
        var component = graph.component(targetNode.getPos());
        if (component == null || !network.id().equals(component.id())) return Optional.empty();

        if (LinkHandler.pruneIfAir(level, metadata)) return Optional.empty();
        if (!metadata.settings().linkType().teleportTarget()
                || !metadata.isAccessibleBy(player.getUUID())) {
            return Optional.empty();
        }

        RoutePlan route = routeCache.resolve(graph, sourceNode, targetNode);
        if (route.isEmpty()) return Optional.empty();
        DestinationContext context = new DestinationContext(
                player, level, graph, sourceNode, targetNode, network, () -> route);
        for (var filter : filters) {
            if (!filter.allow(context)) return Optional.empty();
        }
        return Optional.of(context);
    }

    private static List<DestinationResponseS2C.DestinationInfo> toDestinationInfos(
            List<DestinationContext> destinations, Map<DestinationContext, DestinationMetadata> authorized) {
        var providers = TravelRegistry.destinationPresentationProviders();
        int remaining = DestinationResponseS2C.MAX_PRESENTATION_BYTES;
        List<DestinationResponseS2C.DestinationInfo> infos = new ArrayList<>(
                Math.min(destinations.size(), DestinationResponseS2C.MAX_DESTINATIONS));
        for (DestinationContext context : destinations) {
            if (infos.size() == DestinationResponseS2C.MAX_DESTINATIONS) {
                ViaRomana.LOGGER.warn("Truncating destination picker at {} entries", infos.size());
                break;
            }
            Node destination = context.destinationNode();
            RoutePlan route = context.route();
            if (route.isEmpty()) continue;
            // Only the original context can reuse metadata captured before selection policies ran.
            DestinationMetadata meta = authorized.get(context);
            if (meta == null) meta = context.graph().getDestination(destination.getPos()).orElse(null);
            var settings = meta == null ? null : meta.settings();
            List<DestinationPresentationPayload> presentationPayloads = new ArrayList<>();
            for (var provider : providers) {
                if (remaining == 0 || presentationPayloads.size() == DestinationResponseS2C.MAX_PAYLOADS) break;
                for (var payload : provider.payloads(context)) {
                    int bytes = DestinationResponseS2C.payloadBytes(payload);
                    if (bytes == 0 || bytes > remaining) continue;
                    presentationPayloads.add(payload);
                    remaining -= bytes;
                    if (presentationPayloads.size() == DestinationResponseS2C.MAX_PAYLOADS) break;
                }
            }
            infos.add(new DestinationResponseS2C.DestinationInfo(
                    destination.getBlockPos(), settings == null ? "Unknown" : settings.name(), route.distance(),
                    settings == null ? DestinationIcon.SIGNPOST : settings.icon(), presentationPayloads));
        }
        return List.copyOf(infos);
    }

    private static TravelStartResult fail(ServerPlayer player, Component message) {
        EntityCompat.displayClientMessage(player, message, true);
        return TravelStartResult.failed(message);
    }

    private static final class RouteCache {
        private final boolean multipleDestinations;
        private PathGraph.ShortestPaths shortestPaths;

        private RouteCache(boolean multipleDestinations) {
            this.multipleDestinations = multipleDestinations;
        }

        private RoutePlan resolve(PathGraph graph, Node sourceNode, Node targetNode) {
            long target = targetNode.getPos();
            if (!multipleDestinations) return new RoutePlan(graph.findPath(sourceNode.getPos(), target));
            if (shortestPaths == null) shortestPaths = graph.shortestPaths(sourceNode.getPos());
            return RoutePlan.deferred(shortestPaths.costTo(target), () -> shortestPaths.pathTo(target));
        }
    }

    private static final class RuleBackedLifecycle implements TravelLifecycle {
        private final TravelContext context;
        private final TravelCost.Payment payment;
        private final List<TravelRule> rules;
        private int started;
        private boolean closed;

        private RuleBackedLifecycle(TravelContext context, TravelCost.Payment payment, List<TravelRule> rules) {
            this.payment = payment;
            this.context = context;
            this.rules = rules;
        }

        private void start(TravelStartResult result) {
            while (!closed && started < rules.size()) {
                // Count the rule before calling it so a throwing start still gets cleanup.
                TravelRule rule = rules.get(started++);
                rule.onStarted(context, result);
            }
        }

        private void onEnded(TravelCancelReason reason) {
            for (int i = 0; i < started; i++) {
                TravelRule rule = rules.get(i);
                try {
                    if (reason == null) rule.onCompleted(context);
                    else rule.onCanceled(context, reason);
                } catch (RuntimeException error) {
                    ViaRomana.LOGGER.error("Travel cleanup failed for {}", rule.getClass().getName(), error);
                }
            }
        }

        @Override
        public void commitPayment() {
            if (!closed) payment.complete();
        }

        @Override
        public void complete() {
            if (closed) return;
            closed = true;
            payment.complete();
            onEnded(null);
        }

        @Override
        public void cancel(TravelCancelReason reason) {
            if (closed) return;
            closed = true;
            payment.cancel();
            onEnded(reason);
        }
    }
}
