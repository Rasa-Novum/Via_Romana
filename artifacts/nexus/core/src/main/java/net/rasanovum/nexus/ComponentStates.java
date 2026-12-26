package net.rasanovum.nexus;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** Runtime state follows component changes without triggering saves or replication. */
public final class ComponentStates<N extends NetworkNode, S> {
    private final NetworkGraph<N> graph;
    private final Function<NetworkGraph.Component, S> factory;
    private final BiConsumer<NetworkGraph.Component, S> onUpdate;
    private final BiConsumer<UUID, S> onRemove;
    private final Map<UUID, S> states = new LinkedHashMap<>();

    public ComponentStates(NetworkGraph<N> graph, Function<NetworkGraph.Component, S> factory) {
        this(graph, factory, (component, state) -> {}, (id, state) -> {});
    }

    public ComponentStates(
            NetworkGraph<N> graph, Function<NetworkGraph.Component, S> factory,
            BiConsumer<NetworkGraph.Component, S> onUpdate, BiConsumer<UUID, S> onRemove) {
        this.graph = Objects.requireNonNull(graph, "graph");
        this.factory = Objects.requireNonNull(factory, "factory");
        this.onUpdate = Objects.requireNonNull(onUpdate, "onUpdate");
        this.onRemove = Objects.requireNonNull(onRemove, "onRemove");
        this.graph.onChange(this::reconcile);
    }

    public Optional<S> find(UUID componentId) { return Optional.ofNullable(states.get(componentId)); }

    public Optional<S> getOrCreate(UUID componentId) { return graph.component(componentId).map(this::create); }

    public S getOrCreate(NetworkGraph.Component component) {
        Objects.requireNonNull(component, "component");
        if (graph.component(component.id()).isEmpty()) {
            throw new IllegalArgumentException("Component is not part of this graph: " + component.id());
        }
        return create(component);
    }

    private S create(NetworkGraph.Component component) {
        return states.computeIfAbsent(component.id(), ignored -> Objects.requireNonNull(factory.apply(component)));
    }

    public Optional<S> getForNode(long position) {
        NetworkGraph.Component component = graph.component(position);
        return component == null ? Optional.empty() : Optional.of(create(component));
    }

    /** Visit only components that already have state. */
    public void forEachActive(BiConsumer<NetworkGraph.Component, S> consumer) {
        for (Map.Entry<UUID, S> entry : List.copyOf(states.entrySet())) {
            graph.component(entry.getKey()).ifPresent(component -> consumer.accept(component, entry.getValue()));
        }
    }

    /** Create missing state before visiting each component. */
    public void forEachComponent(BiConsumer<NetworkGraph.Component, S> consumer) {
        for (NetworkGraph.Component component : graph.components()) {
            consumer.accept(component, create(component));
        }
    }

    public int size() { return states.size(); }

    public void clear() {
        List<Map.Entry<UUID, S>> removed = List.copyOf(states.entrySet());
        states.clear();
        removed.forEach(entry -> onRemove.accept(entry.getKey(), entry.getValue()));
    }

    private void reconcile(GraphChange change) {
        change.removedScopeIds().forEach(this::remove);
        for (UUID updatedId : change.updatedScopeIds()) {
            S existing = states.get(updatedId);
            if (existing == null) continue;
            NetworkGraph.Component component = graph.component(updatedId).orElse(null);
            if (component == null) remove(updatedId);
            else onUpdate.accept(component, existing);
        }
    }
    private void remove(UUID id) {
        S removed = states.remove(id);
        if (removed != null) onRemove.accept(id, removed);
    }
}
