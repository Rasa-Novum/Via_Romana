package net.rasanovum.viaromana.api.group;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.rasanovum.viaromana.api.group.Group.ExternalRef;
import net.rasanovum.viaromana.group.GroupRegistry;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.DestinationSettings;
import net.rasanovum.viaromana.path.KeyedRegistry;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import org.jetbrains.annotations.Nullable;

/** Direct mutations trust the caller to enforce governance for player requests. */
public final class GroupApi {
    public enum Action {
        CREATE_ROOT, CREATE_CHILD, ATTACH_DESTINATION, EDIT, MOVE, DETACH_CHILD, DISSOLVE
    }

    /** The first non-pass decision overrides built-in governance. */
    public interface PermissionProvider {
        ResourceLocation id();

        default int priority() { return 0; }

        PermissionDecision check(ServerLevel level, ServerPlayer player, Action action,
                @Nullable Group target, @Nullable Group newParent);
    }

    public record PermissionDecision(Outcome outcome, @Nullable Component reason) {
        public enum Outcome { PASS, ALLOW, DENY }

        public static PermissionDecision pass() { return new PermissionDecision(Outcome.PASS, null); }
        public static PermissionDecision allow() { return new PermissionDecision(Outcome.ALLOW, null); }
        public static PermissionDecision deny(@Nullable Component reason) { return new PermissionDecision(Outcome.DENY, reason); }
    }

    /** The first enforcement takes precedence over every suggestion. */
    public interface AssignmentProvider {
        ResourceLocation id();

        default int priority() { return 0; }

        Assignment resolve(ServerLevel level, @Nullable ServerPlayer player, BlockPos signPos, BlockPos nodePos);
    }

    public record Assignment(Mode mode, @Nullable UUID groupId) {
        public enum Mode { NONE, SUGGEST, ENFORCE }

        public static Assignment none() { return new Assignment(Mode.NONE, null); }
        public static Assignment suggest(UUID groupId) { return new Assignment(Mode.SUGGEST, Objects.requireNonNull(groupId)); }
        public static Assignment enforce(UUID groupId) { return new Assignment(Mode.ENFORCE, Objects.requireNonNull(groupId)); }
    }

    private static final KeyedRegistry<PermissionProvider> PERMISSION_PROVIDERS =
            new KeyedRegistry<>("group permission provider", provider -> Objects.requireNonNull(provider.id(), "id"));
    private static volatile List<PermissionProvider> orderedPermissionProviders = List.of();

    private static final KeyedRegistry<AssignmentProvider> ASSIGNMENT_PROVIDERS =
            new KeyedRegistry<>("group assignment provider", provider -> Objects.requireNonNull(provider.id(), "id"));
    private static volatile List<AssignmentProvider> orderedAssignmentProviders = List.of();

    public static synchronized void registerPermissionProvider(PermissionProvider provider) {
        PERMISSION_PROVIDERS.register(provider);
        orderedPermissionProviders =
                PERMISSION_PROVIDERS.ordered(Comparator.comparingInt(PermissionProvider::priority).reversed());
    }

    public static synchronized void registerAssignmentProvider(AssignmentProvider provider) {
        ASSIGNMENT_PROVIDERS.register(provider);
        orderedAssignmentProviders =
                ASSIGNMENT_PROVIDERS.ordered(Comparator.comparingInt(AssignmentProvider::priority).reversed());
    }

    public static List<PermissionProvider> permissionProviders() { return orderedPermissionProviders; }

    public static Assignment resolveAssignment(
            ServerLevel level, @Nullable ServerPlayer player, BlockPos signPos, BlockPos nodePos) {
        Assignment suggestion = Assignment.none();
        for (AssignmentProvider provider : orderedAssignmentProviders) {
            Assignment result = provider.resolve(level, player, signPos, nodePos);
            if (result == null || result.mode() == Assignment.Mode.NONE || result.groupId() == null) continue;
            if (result.mode() == Assignment.Mode.ENFORCE) return result;
            if (suggestion.mode() == Assignment.Mode.NONE) suggestion = result;
        }
        return suggestion;
    }

    public static Optional<Group> get(Level level, @Nullable UUID id) { return GroupStore.get(level).get(id); }
    public static Optional<Group> byExternal(Level level, @Nullable ExternalRef ref) { return GroupStore.get(level).byExternal(ref); }
    public static List<Group> all(Level level) { return GroupStore.get(level).all(); }
    public static List<Group> roots(Level level) { return GroupStore.get(level).roots(); }
    public static List<Group> children(Level level, @Nullable UUID parentId) { return GroupStore.get(level).children(parentId); }
    public static List<Group> lineage(Level level, @Nullable UUID groupId) { return GroupStore.get(level).lineage(groupId); }
    public static List<Group> ancestors(Level level, @Nullable UUID groupId) { return GroupStore.get(level).ancestors(groupId); }
    public static List<Group> descendants(Level level, UUID groupId) { return GroupStore.get(level).descendants(groupId); }
    public static boolean isDescendantOf(Level level, @Nullable UUID groupId, @Nullable UUID ancestorId) { return GroupStore.get(level).isDescendantOf(groupId, ancestorId); }
    public static Optional<Group> findContaining(Level level, int blockX, int blockZ) { return GroupStore.get(level).findContaining(blockX, blockZ); }

    public static Optional<Group> groupOf(Level level, long nodePos) {
        return PathNetwork.TYPE.get(level).getDestination(nodePos)
                .map(meta -> meta.settings().group())
                .flatMap(group -> get(level, group.id()));
    }

    public static List<Group> lineageOf(Level level, long nodePos) {
        return groupOf(level, nodePos).map(group -> lineage(level, group.id())).orElse(List.of());
    }

    public static boolean isMemberOf(Level level, long nodePos, @Nullable UUID groupId) {
        if (groupId == null) return false;
        UUID assignedId = groupOf(level, nodePos).map(Group::id).orElse(null);
        return assignedId != null && (assignedId.equals(groupId) || isDescendantOf(level, assignedId, groupId));
    }

    public static List<Node> destinationsIn(Level level, UUID groupId, boolean includeDescendants) {
        GroupRegistry registry = GroupStore.get(level);
        if (!registry.contains(groupId)) return List.of();
        PathGraph graph = PathNetwork.TYPE.get(level);
        List<UUID> targetIds = new ArrayList<>();
        targetIds.add(groupId);
        if (includeDescendants) {
            registry.descendants(groupId).forEach(child -> targetIds.add(child.id()));
        }
        List<Node> nodes = new ArrayList<>();
        for (UUID id : targetIds) {
            var positions = graph.records().indexed(PathNetwork.DESTINATION, PathNetwork.GROUP, id);
            for (var it = positions.iterator(); it.hasNext(); ) {
                graph.node(it.nextLong()).ifPresent(nodes::add);
            }
        }
        return List.copyOf(nodes);
    }

    public static Group create(ServerLevel level, Group.Draft draft) { return create(level, draft, null); }

    public static Group create(ServerLevel level, Group.Draft draft, @Nullable ServerPlayer actor) {
        Objects.requireNonNull(draft, "draft");
        GroupRegistry registry = GroupStore.server(level);
        UUID id = draft.id() != null ? draft.id() : UUID.randomUUID();
        if (registry.contains(id)) throw new IllegalArgumentException("Group already exists with id " + id);
        Group created = draft.build(id, false, null);
        mutate(level, actor, null, created, GroupEvents.Action.CREATED);
        return created;
    }

    public static Group upsert(ServerLevel level, Group.Draft draft) { return upsert(level, draft, null); }

    public static Group upsert(ServerLevel level, Group.Draft draft, @Nullable ServerPlayer actor) {
        return ensureHierarchy(level, List.of(Objects.requireNonNull(draft, "draft")), actor).get(0);
    }

    /** Each draft after the first inherits the preceding group's ID as its parent. */
    public static List<Group> ensureHierarchy(ServerLevel level, List<Group.Draft> pathFromRoot) {
        return ensureHierarchy(level, pathFromRoot, null);
    }

    public static List<Group> ensureHierarchy(
            ServerLevel level, List<Group.Draft> pathFromRoot, @Nullable ServerPlayer actor) {
        Objects.requireNonNull(pathFromRoot, "pathFromRoot");
        if (pathFromRoot.isEmpty()) return List.of();
        GroupRegistry registry = GroupStore.server(level);
        GroupRegistry staged = pathFromRoot.size() == 1 ? registry : registry.copy();
        List<Group> resolvedPath = new ArrayList<>(pathFromRoot.size());
        List<Group> changed = new ArrayList<>();
        List<GroupEvents.Change> events = new ArrayList<>();
        UUID previousId = null;
        for (int i = 0; i < pathFromRoot.size(); i++) {
            Group.Draft draft = Objects.requireNonNull(pathFromRoot.get(i), "draft");
            boolean forceParent = i > 0;
            Group existing = staged.get(draft.id()).or(() -> staged.byExternal(draft.external())).orElse(null);
            Group resolved = existing == null
                    ? draft.build(draft.id() != null ? draft.id() : UUID.randomUUID(), forceParent, previousId)
                    : draft.applyTo(existing, forceParent, previousId);
            installMutation(staged, level, actor, existing, resolved, null, changed, events);
            resolvedPath.add(resolved);
            previousId = resolved.id();
        }
        if (staged != registry) changed.forEach(registry::put);
        publish(level, changed, events);
        return List.copyOf(resolvedPath);
    }

    public static Optional<Group> update(ServerLevel level, UUID groupId, Consumer<Group.Draft> edit) {
        return update(level, groupId, null, edit);
    }

    public static Optional<Group> update(
            ServerLevel level, UUID groupId, @Nullable ServerPlayer actor, Consumer<Group.Draft> edit) {
        return GroupStore.server(level).get(groupId)
                .map(existing -> mutate(level, actor, existing, existing.with(edit), GroupEvents.Action.UPDATED));
    }

    public static Optional<Group> reparent(ServerLevel level, UUID groupId, @Nullable UUID newParentId) {
        return reparent(level, groupId, newParentId, null);
    }

    public static Optional<Group> reparent(
            ServerLevel level, UUID groupId, @Nullable UUID newParentId, @Nullable ServerPlayer actor) {
        GroupRegistry registry = GroupStore.server(level);
        Group existing = registry.get(groupId).orElse(null);
        if (existing == null || Objects.equals(existing.parentId(), newParentId)) return Optional.ofNullable(existing);
        if (!registry.canReparent(groupId, newParentId)) return Optional.empty();
        return Optional.of(mutate(level, actor, existing, existing.with(d -> d.parent(newParentId)), GroupEvents.Action.REPARENTED));
    }

    public static boolean dissolve(ServerLevel level, UUID groupId) { return dissolve(level, groupId, null); }

    public static boolean dissolve(ServerLevel level, UUID groupId, @Nullable ServerPlayer actor) {
        GroupRegistry registry = GroupStore.server(level);
        GroupRegistry.DissolveResult result = registry.dissolve(groupId).orElse(null);
        if (result == null) return false;
        Group removed = result.removed();
        Group newParent = registry.get(removed.parentId()).orElse(null);
        GroupStore.reassignDestinationsOnDissolve(level, groupId, newParent);
        GroupStore.markDirtyAndSyncDelete(level, groupId, result.reparentedChildren());
        GroupEvents.changed(new GroupEvents.Change(level, actor, GroupEvents.Action.DISSOLVED, removed, null));
        for (Group reparentedChild : result.reparentedChildren()) {
            GroupEvents.changed(new GroupEvents.Change(
                    level, actor, GroupEvents.Action.REPARENTED, reparentedChild.with(d -> d.parent(groupId)), reparentedChild));
        }
        return true;
    }

    public static boolean assignDestination(ServerLevel level, long nodePos, @Nullable UUID groupId) {
        PathGraph graph = PathNetwork.TYPE.server(level);
        DestinationMetadata meta = graph.getDestination(nodePos).orElse(null);
        if (meta == null) return false;
        DestinationSettings.GroupRef nextGroup = null;
        if (groupId != null) {
            Group group = GroupStore.server(level).get(groupId).orElse(null);
            if (group == null) return false;
            nextGroup = new DestinationSettings.GroupRef(group.id(), group.name());
        }
        return graph.setDestination(
                nodePos,
                new DestinationMetadata(meta.signPos(), meta.privateOwner(), meta.settings().withGroup(nextGroup)));
    }

    private static Group mutate(ServerLevel level, @Nullable ServerPlayer actor,
                                @Nullable Group previous, Group next, GroupEvents.Action action) {
        List<Group> changed = new ArrayList<>();
        List<GroupEvents.Change> events = new ArrayList<>();
        installMutation(GroupStore.server(level), level, actor, previous, next, action, changed, events);
        publish(level, changed, events);
        return changed.isEmpty() ? previous : next;
    }

    private static void installMutation(GroupRegistry registry, ServerLevel level, @Nullable ServerPlayer actor,
                                        @Nullable Group previous, Group next,
                                        @Nullable GroupEvents.Action action,
                                        List<Group> changed, List<GroupEvents.Change> events) {
        if (next.equals(previous)) return;
        registry.put(next);
        changed.add(next);
        if (action == null && previous == null) action = GroupEvents.Action.CREATED;
        if (action != null) {
            events.add(new GroupEvents.Change(level, actor, action, previous, next));
            return;
        }
        if (!Objects.equals(previous.parentId(), next.parentId())) {
            events.add(new GroupEvents.Change(level, actor, GroupEvents.Action.REPARENTED, previous, next));
        }
        if (!next.with(d -> d.parent(previous.parentId())).equals(previous)) {
            events.add(new GroupEvents.Change(level, actor, GroupEvents.Action.UPDATED, previous, next));
        }
    }

    private static void publish(ServerLevel level, List<Group> changed, List<GroupEvents.Change> events) {
        if (changed.isEmpty()) return;
        GroupStore.markDirtyAndSyncUpsert(level, changed);
        events.forEach(GroupEvents::changed);
    }

    private GroupApi() {}
}
