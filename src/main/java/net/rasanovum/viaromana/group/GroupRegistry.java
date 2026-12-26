package net.rasanovum.viaromana.group;

import com.mojang.serialization.Codec;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.rosetta.network.PacketBuffers;
import net.rasanovum.rosetta.attachment.RosettaAttachments;
import net.rasanovum.rosetta.nbt.NbtCompat;
import net.rasanovum.rosetta.network.PacketPages;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.api.group.Group.ExternalRef;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.api.group.GroupTerritory;
import org.jetbrains.annotations.Nullable;

public final class GroupRegistry {
    public static final int MAX_DEPTH = 8;
    public static final int MAX_GROUPS = 4096;

    public static final Codec<GroupRegistry> CODEC =
            RosettaAttachments.nbtCodec(GroupRegistry::new, GroupRegistry::toNbt, GroupRegistry::loadNbt);

    public record DissolveResult(Group removed, List<Group> reparentedChildren) {}

    private final Map<UUID, Group> byId = new LinkedHashMap<>();
    private final Map<UUID, Set<UUID>> childrenByParent = new HashMap<>();
    private final Map<ExternalRef, UUID> byExternal = new HashMap<>();

    private record Territory(Group group, BoundingBox bounds, int depth, long area) {
        boolean contains(int x, int z) {
            return x >= bounds.minX() && x <= bounds.maxX() && z >= bounds.minZ() && z <= bounds.maxZ()
                    && group.territory().contains(x, z);
        }
    }

    private List<Territory> territories;

    public GroupRegistry copy() {
        GroupRegistry copy = new GroupRegistry();
        byId.forEach(copy::install);
        return copy;
    }

    public Optional<Group> get(@Nullable UUID id) {
        return Optional.ofNullable(byId.get(id));
    }

    public boolean contains(@Nullable UUID id) { return id != null && byId.containsKey(id); }

    public Optional<Group> byExternal(@Nullable ExternalRef ref) {
        return get(byExternal.get(ref));
    }

    public List<Group> all() { return List.copyOf(byId.values()); }

    public List<Group> roots() { return children(null); }

    public List<Group> children(@Nullable UUID parentId) {
        return childIds(parentId).stream().map(byId::get)
                .sorted(Comparator.comparing(Group::name, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    private Set<UUID> childIds(@Nullable UUID parentId) { return childrenByParent.getOrDefault(parentId, Set.of()); }

    public int depth(@Nullable UUID id) { return parentChain(id).size(); }

    public int maxSubtreeHeight(UUID id) {
        if (!byId.containsKey(id)) return 0;
        int maxChild = 0;
        for (UUID child : childIds(id)) {
            maxChild = Math.max(maxChild, maxSubtreeHeight(child));
        }
        return 1 + maxChild;
    }

    /** Includes the group itself, ordered from root to leaf. */
    public List<Group> lineage(@Nullable UUID id) {
        List<Group> path = parentChain(id);
        Collections.reverse(path);
        return List.copyOf(path);
    }

    /** Starts with the parent and ends at the root. */
    public List<Group> ancestors(@Nullable UUID id) {
        return get(id).map(group -> List.copyOf(parentChain(group.parentId()))).orElse(List.of());
    }

    public List<Group> descendants(UUID id) {
        if (!contains(id)) return List.of();
        List<Group> result = new ArrayList<>();
        ArrayDeque<UUID> queue = new ArrayDeque<>(childIds(id));
        while (!queue.isEmpty()) {
            UUID current = queue.removeFirst();
            result.add(byId.get(current));
            queue.addAll(childIds(current));
        }
        return List.copyOf(result);
    }

    public boolean isDescendantOf(@Nullable UUID groupId, @Nullable UUID ancestorId) {
        return ancestorId != null && !ancestorId.equals(groupId)
                && ancestors(groupId).stream().anyMatch(group -> ancestorId.equals(group.id()));
    }

    public boolean canReparent(UUID groupId, @Nullable UUID newParentId) {
        if (!byId.containsKey(groupId) || groupId.equals(newParentId)) return false;
        if (newParentId != null && (!byId.containsKey(newParentId) || isDescendantOf(newParentId, groupId))) return false;
        return depth(newParentId) + maxSubtreeHeight(groupId) <= MAX_DEPTH;
    }

    public void put(Group group) {
        Objects.requireNonNull(group, "group");
        UUID id = group.id();
        UUID parentId = group.parentId();
        if (parentId != null && !byId.containsKey(parentId)) {
            throw new IllegalArgumentException("Unknown parent group " + parentId);
        }
        Group previous = byId.get(id);
        boolean updating = previous != null;
        if (!updating && byId.size() >= MAX_GROUPS) {
            throw new IllegalArgumentException("Group limit of " + MAX_GROUPS + " reached");
        }
        if (updating && !Objects.equals(previous.parentId(), parentId) && !canReparent(id, parentId)) {
            throw new IllegalArgumentException("Invalid reparent for group " + id + " under " + parentId);
        }
        if (!updating && depth(parentId) + 1 > MAX_DEPTH) {
            throw new IllegalArgumentException("Group exceeds maximum hierarchy depth of " + MAX_DEPTH);
        }
        UUID existingExternal = byExternal.get(group.external());
        if (existingExternal != null && !existingExternal.equals(id)) {
            throw new IllegalArgumentException("Duplicate ExternalRef " + group.external());
        }

        validateEncoding(group);
        install(id, group);
    }

    private static void validateEncoding(Group group) {
        if (!group.emblem().validSchema()) throw new IllegalArgumentException("Invalid group emblem");
        // Reserve space for the longest dimension ID, deletion UUID and list framing.
        PacketBuffers.encodedSize(PacketPages.MAX_BYTES - 100 * 1024, buffer -> Group.CODEC.write(buffer, group));
    }

    public Optional<DissolveResult> dissolve(UUID id) {
        Group removed = byId.get(id);
        if (removed == null) return Optional.empty();
        install(id, null);
        List<Group> reparented = new ArrayList<>();
        for (UUID childId : List.copyOf(childIds(id))) {
            Group child = byId.get(childId).with(d -> d.parent(removed.parentId()));
            install(childId, child);
            reparented.add(child);
        }
        return Optional.of(new DissolveResult(removed, List.copyOf(reparented)));
    }

    /** Prefer greater depth, then smaller bounding area. */
    public Optional<Group> findContaining(int blockX, int blockZ) {
        if (territories == null) {
            territories = byId.values().stream()
                    .filter(group -> group.territory() != null && !group.territory().polygons().isEmpty())
                    .map(group -> {
                        BoundingBox bounds = group.territory().bounds();
                        return new Territory(group, bounds, depth(group.id()), GroupTerritory.boundingArea(bounds));
                    })
                    .sorted(Comparator.comparingInt(Territory::depth).reversed()
                            .thenComparingLong(Territory::area)
                            .thenComparing(entry -> entry.group().id()))
                    .toList();
        }
        for (Territory territory : territories) {
            if (territory.contains(blockX, blockZ)) return Optional.of(territory.group());
        }
        return Optional.empty();
    }

    public void clear() {
        territories = null;
        byId.clear();
        childrenByParent.clear();
        byExternal.clear();
    }

    public void replaceAll(Collection<Group> groups) {
        clear();
        if (groups == null || groups.isEmpty()) return;
        List<Group> intended = new ArrayList<>();
        for (Group group : groups) {
            if (group == null) continue;
            if (byId.size() >= MAX_GROUPS) {
                ViaRomana.LOGGER.warn("Truncating group registry at limit {}", MAX_GROUPS);
                break;
            }
            if (group.external() != null && byExternal.containsKey(group.external())) {
                ViaRomana.LOGGER.warn("Dropping duplicate ExternalRef {} on group {}", group.external(), group.id());
                group = group.with(d -> d.external(null));
            }
            if (!byId.containsKey(group.id())) {
                try {
                    validateEncoding(group);
                } catch (RuntimeException error) {
                    ViaRomana.LOGGER.warn("Skipping unencodable group {}", group.id(), error);
                    continue;
                }
                install(group.id(), group.with(d -> d.parent(null)));
                intended.add(group);
            }
        }

        for (Group target : intended) {
            UUID parentId = target.parentId();
            if (parentId == null) continue;
            if (canReparent(target.id(), parentId)) {
                install(target.id(), target);
            } else {
                ViaRomana.LOGGER.warn(
                        "Detaching invalid parent {} from group {} during registry load", parentId, target.id());
            }
        }
    }

    public CompoundTag toNbt() {
        CompoundTag root = new CompoundTag();
        ListTag list = new ListTag();
        byId.values().forEach(group -> list.add(group.toNbt()));
        root.put("groups", list);
        return root;
    }

    public void loadNbt(CompoundTag tag) {
        ListTag list = NbtCompat.getList(tag, "groups", 10);
        int count = Math.min(list.size(), MAX_GROUPS);
        if (count < list.size()) ViaRomana.LOGGER.warn("Truncating saved group registry at {}", count);
        List<Group> decoded = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            try {
                decoded.add(Group.fromNbt(NbtCompat.getCompound(list, i)));
            } catch (RuntimeException error) {
                ViaRomana.LOGGER.warn("Skipping invalid group NBT entry at index {}", i, error);
            }
        }
        replaceAll(decoded);
    }

    private List<Group> parentChain(@Nullable UUID id) {
        List<Group> path = new ArrayList<>();
        while (id != null && path.size() < MAX_DEPTH) {
            Group group = byId.get(id);
            if (group == null || path.contains(group)) break;
            path.add(group);
            id = group.parentId();
        }
        return path;
    }

    private void install(UUID id, @Nullable Group group) {
        territories = null;
        Group previous = group == null ? byId.remove(id) : byId.put(id, group);
        if (previous != null) {
            Set<UUID> siblings = childrenByParent.get(previous.parentId());
            siblings.remove(id);
            if (siblings.isEmpty()) childrenByParent.remove(previous.parentId());
            if (previous.external() != null) byExternal.remove(previous.external(), id);
        }
        if (group != null) {
            childrenByParent.computeIfAbsent(group.parentId(), ignored -> new LinkedHashSet<>()).add(id);
            if (group.external() != null) byExternal.put(group.external(), id);
        }
    }
}
