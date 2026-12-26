package net.rasanovum.nexus.minecraft;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.rasanovum.nexus.*;
import net.rasanovum.rosetta.util.EntityCompat;

final class NodeEffects<N extends NetworkNode> {
    private final List<NodeEffect<N>> effects = new CopyOnWriteArrayList<>();
    private final Map<UUID, PlayerEffects<N>> active = new HashMap<>();
    private final Map<NodeEffect<N>, Map<Entity, Integer>> occupants = new IdentityHashMap<>();
    private final Set<ResourceLocation> invalidRadii = new HashSet<>();

    private record PlayerEffects<N extends NetworkNode>(ServerPlayer player, Map<NodeEffect<N>, Entity> entities) {}
    private record EffectRange<N extends NetworkNode>(NodeEffect<N> effect, double radius) {}

    synchronized void register(NodeEffect<N> effect) {
        Objects.requireNonNull(effect.id());
        double radius = effect.radius();
        if (!NearestCandidate.validRadius(radius)) throw new IllegalArgumentException("Invalid effect radius");
        if (effects.stream().anyMatch(registered -> registered.id().equals(effect.id()))) {
            throw new IllegalArgumentException("Duplicate effect " + effect.id());
        }
        effects.add(effect);
    }

    boolean empty() { return effects.isEmpty(); }

    void tick(NetworkGraph<N> graph, ServerPlayer player) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) {
            reset(player);
            return;
        }
        UUID playerId = player.getUUID();
        PlayerEffects<N> playerEffects = active.get(playerId);
        if (playerEffects != null && (playerEffects.player() != player || graph.size() == 0)) {
            remove(playerEffects, false);
            playerEffects = null;
        }
        if (graph.size() == 0) return;

        Entity entity = player.getVehicle();
        if (entity == null) entity = player;
        long origin = entity.blockPosition().asLong();
        int effectCount = effects.size();
        if (effectCount == 1) {
            NodeEffect<N> effect = effects.get(0);
            double radius = radius(effect);
            N nearest = radius < 0 ? null : graph.nearest(origin, radius, effect::appliesTo).orElse(null);
            playerEffects = update(playerEffects, effect, player, entity, nearest);
        } else {
            List<EffectRange<N>> ranges = new ArrayList<>(effectCount);
            double maxRadius = -1;
            for (NodeEffect<N> effect : effects) {
                double radius = radius(effect);
                ranges.add(new EffectRange<>(effect, radius));
                maxRadius = Math.max(maxRadius, radius);
            }
            List<N> nearby = maxRadius < 0 ? List.of() : graph.nearby(origin, maxRadius);
            for (EffectRange<N> range : ranges) {
                NearestCandidate<N> query = new NearestCandidate<>(origin, range.radius(),
                        NetworkNode::getPos, range.effect()::appliesTo, (next, previous) -> false);
                nearby.forEach(query::test);
                playerEffects = update(playerEffects, range.effect(), player, entity, query.result().orElse(null));
            }
        }
        if (playerEffects != null && playerEffects.entities().isEmpty()) active.remove(playerId);
    }

    private double radius(NodeEffect<N> effect) {
        double radius = effect.radius();
        if (!NearestCandidate.validRadius(radius)) {
            if (invalidRadii.add(effect.id())) {
                NetworkRuntime.LOGGER.warn("Skipping node effect {} with invalid radius {}", effect.id(), radius);
            }
            return -1;
        }
        invalidRadii.remove(effect.id());
        return radius;
    }

    private PlayerEffects<N> update(PlayerEffects<N> playerEffects, NodeEffect<N> effect,
                                    ServerPlayer player, Entity entity, N nearest) {
        Entity previous = playerEffects == null ? null : playerEffects.entities().get(effect);
        if (previous != null && (previous != entity || nearest == null)) {
            leave(effect, player, previous, false);
            playerEffects.entities().remove(effect);
        }
        if (nearest == null) return playerEffects;
        if (playerEffects == null) {
            playerEffects = new PlayerEffects<>(player, new IdentityHashMap<>());
            active.put(player.getUUID(), playerEffects);
        }
        NodeEffect.Context<N> context =
                new NodeEffect.Context<>(player, entity, (ServerLevel) EntityCompat.getPlayerServerLevel(player), nearest);
        if (playerEffects.entities().putIfAbsent(effect, entity) == null) {
            Map<Entity, Integer> counts = occupants.computeIfAbsent(effect, ignored -> new IdentityHashMap<>());
            counts.merge(entity, 1, Integer::sum);
            effect.onEnter(context);
        }
        effect.onTick(context);
        return playerEffects;
    }

    void reset(ServerPlayer player) {
        PlayerEffects<N> playerEffects = active.get(player.getUUID());
        if (playerEffects != null && playerEffects.player() == player) remove(playerEffects, true);
    }

    private void remove(PlayerEffects<N> playerEffects, boolean reset) {
        leaveAll(playerEffects, reset);
        active.remove(playerEffects.player().getUUID());
    }

    private void leaveAll(PlayerEffects<N> playerEffects, boolean reset) {
        var entries = playerEffects.entities().entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            leave(entry.getKey(), playerEffects.player(), entry.getValue(), reset);
            entries.remove();
        }
    }

    private void leave(NodeEffect<N> effect, ServerPlayer player, Entity entity, boolean reset) {
        effect.onPlayerExit(player);
        Map<Entity, Integer> counts = occupants.get(effect);
        int count = counts.get(entity);
        if (count > 1) {
            counts.put(entity, count - 1);
            return;
        }
        if (reset) effect.onReset(entity);
        else effect.onExit(entity);
        counts.remove(entity);
        if (counts.isEmpty()) occupants.remove(effect);
    }

    void clear() {
        active.values().forEach(playerEffects -> leaveAll(playerEffects, true));
        active.clear();
        invalidRadii.clear();
        effects.forEach(NodeEffect::clear);
    }
}
