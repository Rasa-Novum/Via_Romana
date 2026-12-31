package net.rasanovum.nexus.minecraft;

import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.rasanovum.nexus.*;
import net.rasanovum.rosetta.attachment.LevelAttachmentKey;
import net.rasanovum.rosetta.attachment.RosettaAttachments;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.network.SyncRequests;
import net.rasanovum.rosetta.util.EntityCompat;

public final class MinecraftNetwork<N extends NetworkNode, G extends NetworkGraph<N>> {
    @FunctionalInterface
    public interface ClientListener {
        void changed(ResourceKey<Level> dimension, GraphChange change, boolean replaced);
    }

    private static final int MAX_QUEUED_PARTS = 256;
    private final ResourceLocation id;
    private final boolean synced;
    private final Supplier<G> factory;
    private final NetworkCodec<N> codec;
    private final LevelAttachmentKey<G> attachment;
    private final Function<ServerLevel, Optional<G>> legacyLoader;
    private record Loaded<G>(G graph, Consumer<GraphChange> listener) {}
    private final Map<ServerLevel, Loaded<G>> loaded = new IdentityHashMap<>();
    private final List<Runnable> attachedStates = new CopyOnWriteArrayList<>();
    private final NodeEffects<N> effects = new NodeEffects<>();
    private final List<BiConsumer<ServerLevel, GraphChange>> serverListeners = new CopyOnWriteArrayList<>();
    private final List<ClientListener> clientListeners = new CopyOnWriteArrayList<>();
    private final G client;
    private final GraphReplica<N> replica;
    private ResourceKey<Level> clientDimension;
    private long revision;
    private UUID clientSession;
    private Executor worker;
    private Executor owner;
    // A part can finish before the transaction a click or edit is waiting for.
    private CompletableFuture<Void> queue = CompletableFuture.completedFuture(null);
    private CompletableFuture<Void> publication = queue;
    private Throwable syncFailure;
    private int queuedParts;
    private CompletableFuture<G> readiness = new CompletableFuture<>();
    private final Map<UUID, Subscription> subscriptions = new HashMap<>();

    private final SyncRequests<Subscription> requests = new SyncRequests<>((previous, latest) -> latest,
            (request, player) -> {
                if (!request.equals(subscriptions.put(player.getUUID(), request))) sync(player);
            });
    private Function<ServerPlayer, UnaryOperator<Map<RecordType<?>, Object>>> recordFilter;
    // Loaders may resave a failed attachment even when it was never marked dirty.
    private final Map<G, Failure> failures = Collections.synchronizedMap(new WeakHashMap<>());
    private record Failure(Dynamic<?> original, RuntimeException cause) {}

    private record Subscription(ResourceKey<Level> dimension, UUID session) {}

    public MinecraftNetwork(ResourceLocation id, Supplier<G> factory, BufferCodec<List<N>> nodes) {
        this(id, factory, nodes, level -> Optional.empty(), true);
    }

    /** Even an empty attachment suppresses import. Throw on failure to protect the old data. */
    public MinecraftNetwork(ResourceLocation id, Supplier<G> factory, BufferCodec<List<N>> nodes, Function<ServerLevel, Optional<G>> importLegacy) {
        this(id, factory, nodes, importLegacy, true);
    }

    /** Pass false to keep a persistent graph server-side. */
    public MinecraftNetwork(ResourceLocation id, Supplier<G> factory, BufferCodec<List<N>> nodes, Function<ServerLevel, Optional<G>> legacyLoader, boolean synced) {
        this.id = id;
        this.synced = synced;
        this.legacyLoader = Objects.requireNonNull(legacyLoader);
        this.factory = factory;
        this.client = factory.get();
        this.codec = new NetworkCodec<>(client.definition(), nodes);
        this.attachment = RosettaAttachments.level(id.getNamespace()).persistent(id.getPath(), factory, persistenceCodec());
        this.replica = new GraphReplica<>(client);
        NetworkRuntime.register(this);
    }

    public static <N extends NetworkNode, G extends NetworkGraph<N>> MinecraftNetwork<N, G> serverOnly(ResourceLocation id, Supplier<G> factory, BufferCodec<List<N>> nodes) {
        return new MinecraftNetwork<>(id, factory, nodes, level -> Optional.empty(), false);
    }

    public ResourceLocation id() { return id; }

    public boolean synced() { return synced; }

    /** Per-level state expires when the server stops. */
    public <S> Function<ServerLevel, ComponentStates<N, S>> serverStates(Function<NetworkGraph.Component, S> stateFactory, BiConsumer<NetworkGraph.Component, S> onUpdate, BiConsumer<UUID, S> onRemove) {
        Objects.requireNonNull(stateFactory, "stateFactory");
        Objects.requireNonNull(onUpdate, "onUpdate");
        Objects.requireNonNull(onRemove, "onRemove");
        Map<ServerLevel, ComponentStates<N, S>> perLevel = new IdentityHashMap<>();
        attachedStates.add(() -> {
            perLevel.values().forEach(ComponentStates::clear);
            perLevel.clear();
        });
        return level -> perLevel.computeIfAbsent(
                level, owner -> new ComponentStates<>(server(owner), stateFactory, onUpdate, onRemove));
    }

    public NetworkCodec<N> codec() { return codec; }

    public G client() { return client; }

    public ResourceKey<Level> clientDimension() { return clientDimension; }

    public boolean ready() { return replica.ready() && syncFailure == null; }

    public long revision() { return revision; }

    /** Completes after client listeners see the initial snapshot. A world reset cancels it. */
    public CompletionStage<G> whenReady() {
        return readiness.minimalCompletionStage();
    }

    NetworkSyncRequest beginClientSync(ResourceKey<Level> dimension, Executor worker, Executor owner) {
        clearClient();
        this.worker = worker;
        this.owner = owner;
        clientDimension = dimension;
        clientSession = UUID.randomUUID();
        return new NetworkSyncRequest(id, dimension, clientSession);
    }

    void subscribe(ServerPlayer player, ResourceKey<Level> dimension, UUID session) {
        if (!synced || !EntityCompat.getPlayerServerLevel(player).dimension().equals(dimension)) return;
        requests.request(new Subscription(dimension, session), player);
    }

    void unsubscribe(ServerPlayer player) {
        subscriptions.remove(player.getUUID());
        resetEffects(player);
    }

    private void send(ServerPlayer player, NetworkSyncPacket.PreparedPart part) {
        Subscription subscription = subscription(player);
        if (subscription != null) {
            RosettaNetwork.sendToPlayer(
                    part.packet(id, subscription.dimension(), subscription.session()), player);
        }
    }

    private Subscription subscription(ServerPlayer player) {
        Subscription subscription = subscriptions.get(player.getUUID());
        return subscription != null
                && subscription.dimension().equals(EntityCompat.getPlayerServerLevel(player).dimension())
                        ? subscription
                        : null;
    }

    private List<ServerPlayer> subscribers(ServerLevel level) {
        return level.players().stream().filter(player -> subscription(player) != null).toList();
    }

    public G get(Level level) { return level instanceof ServerLevel serverLevel ? server(serverLevel) : client; }

    public G server(ServerLevel level) {
        return loaded.computeIfAbsent(level, owner -> {
            G value;
            try {
                value = attachment.find(owner).orElseGet(() -> {
                    G initial = legacyLoader.apply(owner).orElseGet(factory);
                    attachment.set(owner, initial);
                    return initial;
                });
                Failure failure = failures.get(value);
                if (failure != null) {
                    logUnavailable(owner, failure.cause());
                    return new Loaded<>(value, null);
                }
            } catch (RuntimeException error) {
                logUnavailable(owner, error);
                G unavailable = factory.get();
                unavailable.markUnavailable();
                return new Loaded<>(unavailable, null);
            }
            Consumer<GraphChange> listener = change -> {
                attachment.markDirty(owner);
                if (synced) broadcast(owner, change);
                for (var callback : serverListeners) {
                    try {
                        callback.accept(owner, change);
                    } catch (RuntimeException exception) {
                        NetworkRuntime.LOGGER.warn("Server graph listener failed for {}", id, exception);
                    }
                }
            };
            value.onChange(listener);
            return new Loaded<>(value, listener);
        }).graph();
    }

    private void logUnavailable(ServerLevel level, RuntimeException error) {
        NetworkRuntime.LOGGER.error("Disabled graph {} in {}. Original data preserved. Back up the world, "
                + "repair or restore the attachment or legacy file, then restart.", id, level.dimension(), error);
    }

    public void onServerChange(BiConsumer<ServerLevel, GraphChange> listener) {
        serverListeners.add(Objects.requireNonNull(listener));
    }

    public void onClientChange(ClientListener listener) {
        clientListeners.add(Objects.requireNonNull(listener));
    }

    public void registerEffect(NodeEffect<N> effect) {
        effects.register(effect);
    }

    void tickEffects(ServerLevel level) {
        if (effects.empty()) return;
        G graph = server(level);
        level.players().forEach(player -> effects.tick(graph, player));
    }

    public void resetEffects(ServerPlayer player) {
        effects.reset(player);
    }

    public Codec<G> persistenceCodec() {
        return Codec.PASSTHROUGH.xmap(raw -> {
            try {
                if (!(raw.convert(NbtOps.INSTANCE).getValue() instanceof CompoundTag tag)) {
                    throw new IllegalArgumentException("Expected graph attachment compound");
                }
                G graph = factory.get();
                codec.load(graph, tag);
                return graph;
            } catch (RuntimeException error) {
                G graph = factory.get();
                graph.markUnavailable();
                failures.put(graph, new Failure(raw, error));
                return graph;
            }
        }, graph -> {
            Failure failure = failures.get(graph);
            if (failure != null) return failure.original();
            return new Dynamic<>(NbtOps.INSTANCE, codec.save(graph, new CompoundTag()));
        });
    }

    public void filterRecords(Function<ServerPlayer, UnaryOperator<Map<RecordType<?>, Object>>> filter) {
        recordFilter = Objects.requireNonNull(filter);
    }

    public void sync(ServerPlayer player) {
        if (!synced || subscription(player) == null) return;
        ServerLevel level = EntityCompat.getPlayerServerLevel(player);
        sync(level, List.of(player));
    }

    public void syncAll(ServerLevel level) {
        if (synced) sync(level, subscribers(level));
    }

    private void sync(ServerLevel level, List<ServerPlayer> recipients) {
        if (recipients.isEmpty()) return;
        G graph = server(level);
        if (graph.available()) {
            distribute(level, recipients, GraphReplica.Mode.SNAPSHOT, codec.snapshots(graph, true), List.of());
        }
    }

    private void broadcast(ServerLevel level, GraphChange change) {
        List<ServerPlayer> recipients = subscribers(level);
        if (recipients.isEmpty()) return;
        G network = loaded.get(level).graph();
        GraphReplica.Mode mode = change.topologyChanged() ? GraphReplica.Mode.DELTA : GraphReplica.Mode.METADATA;
        List<GraphSnapshot<N>> snapshots = mode == GraphReplica.Mode.METADATA
                ? network.recordSnapshots(change.recordPositions())
                : change.updatedScopeIds().stream().filter(id -> network.component(id).isPresent())
                        .map(id -> network.snapshot(id, true)).toList();
        distribute(level, recipients, mode, snapshots, List.copyOf(change.removedScopeIds()));
    }

    private void distribute(ServerLevel level, List<ServerPlayer> recipients, GraphReplica.Mode mode, List<GraphSnapshot<N>> snapshots, List<UUID> deleted) {
        if (recordFilter == null) {
            sendParts(level, recipients, mode, snapshots, deleted);
            return;
        }
        // Reuse the public encoding unless filtering changes a row for this player.
        List<ServerPlayer> shared = new ArrayList<>();
        for (ServerPlayer player : recipients) {
            var visible = GraphSnapshot.filterRecords(snapshots, recordFilter.apply(player));
            if (visible == snapshots) shared.add(player);
            else sendParts(level, List.of(player), mode, visible, deleted);
        }
        if (!shared.isEmpty()) sendParts(level, shared, mode, snapshots, deleted);
    }

    private void sendParts(ServerLevel level, List<ServerPlayer> recipients, GraphReplica.Mode mode, List<GraphSnapshot<N>> snapshots, List<UUID> deleted) {
        List<NetworkSyncPacket.PreparedPart> parts;
        try {
            parts = NetworkSyncPacket.prepare(id, level.dimension(), codec, GraphReplica.split(mode, snapshots, deleted, 1200));
        } catch (IllegalArgumentException error) {
            // Replication runs after commit. Its failure must leave other listeners running.
            NetworkRuntime.LOGGER.error("Unable to replicate graph {} in {}; no partial transaction was sent",
                    id, level.dimension(), error);
            return;
        }
        for (var part : parts) recipients.forEach(player -> send(player, part));
    }

    @SuppressWarnings("unchecked")
    void accept(ResourceKey<Level> dimension, UUID session, GraphReplica.Part<?> part) {
        if (!synced || clientSession == null || !clientSession.equals(session) || !Objects.equals(clientDimension, dimension)) return;
        if (queuedParts >= MAX_QUEUED_PARTS) {
            // The normal handshake retries after a reset.
            NetworkRuntime.LOGGER.warn("Resetting overloaded graph subscription for {}", id);
            clearClient();
            publication = CompletableFuture.failedFuture(new IllegalStateException("Graph queue overloaded"));
            return;
        }
        var previous = publication;
        if (part.index() == 0 || publication.isDone()) publication = new CompletableFuture<>();
        var transaction = publication;
        queuedParts++;
        queue = queue.thenCompose(ignored -> {
            if (!session.equals(clientSession)) return CompletableFuture.completedFuture(Optional.<GraphChange>empty());
            queuedParts--;
            // A new transaction supersedes an incomplete multipart update.
            if (part.index() == 0 && !previous.isDone()) previous.cancel(false);
            return replica.accept((GraphReplica.Part<N>) part, worker, owner);
        }).handle((change, error) -> {
            if (!session.equals(clientSession)) {
                transaction.cancel(false);
            } else if (error != null) {
                NetworkRuntime.LOGGER.warn("Rejected graph update for {} in {}", id, dimension, error);
                syncFailure = error;
                if (readiness.isDone()) readiness = new CompletableFuture<>();
                transaction.completeExceptionally(error);
            } else if (change.isPresent()) {
                boolean replaced = part.mode() == GraphReplica.Mode.SNAPSHOT;
                if (replaced) syncFailure = null;
                publish(change.get(), replaced);
                if (syncFailure == null) transaction.complete(null);
                else transaction.completeExceptionally(syncFailure);
            }
            return null;
        });
    }

    CompletableFuture<Void> pendingPublications() { return publication; }

    /** Returns false for an idle graph. Deferred actions run only after successful publication in this session. */
    public boolean deferUntilPublished(Runnable action) {
        if (publication.isDone()) return false;
        publication.thenAccept(ignored -> {
            try {
                action.run();
            } catch (RuntimeException error) {
                NetworkRuntime.LOGGER.warn("Deferred client action failed for {}", id, error);
            }
        });
        return true;
    }

    private void publish(GraphChange accepted, boolean replaced) {
        if (!accepted.changed() && !replaced) return;
        CompletableFuture<G> currentReadiness = readiness;
        revision++;
        notifyClient(clientDimension, accepted, replaced);
        if (ready()) currentReadiness.complete(client);
    }

    private void notifyClient(ResourceKey<Level> dimension, GraphChange change, boolean replaced) {
        for (var listener : clientListeners) {
            try {
                listener.changed(dimension, change, replaced);
            } catch (RuntimeException exception) {
                NetworkRuntime.LOGGER.warn("Client graph listener failed for {}", id, exception);
            }
        }
    }

    public void clearClient() {
        CompletableFuture<G> previous = readiness;
        readiness = new CompletableFuture<>();
        clientSession = null;
        syncFailure = null;
        publication.cancel(false);
        queue = CompletableFuture.completedFuture(null);
        publication = queue;
        queuedParts = 0;
        previous.cancel(false);
        replica.clear();
        clientDimension = null;
        revision++;
        notifyClient(null, GraphChange.noop(), true);
    }

    void clearServer() {
        try {
            effects.clear();
            attachedStates.forEach(Runnable::run);
        } finally {
            for (var entry : loaded.values()) {
                if (entry.listener() != null) entry.graph().removeListener(entry.listener());
            }
            loaded.clear();
            subscriptions.clear();
        }
    }

}
