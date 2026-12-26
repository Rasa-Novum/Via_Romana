package net.rasanovum.viaromana.migration;

import com.google.common.io.ByteStreams;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.GZIPInputStream;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import net.rasanovum.nexus.GraphSnapshot;
import net.rasanovum.nexus.RecordType;
import net.rasanovum.rosetta.nbt.NbtCompat;
import net.rasanovum.rosetta.nbt.NbtStreams;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.network.ServerRequestValidator;
import net.rasanovum.viaromana.path.*;

public final class LegacyPathData {
    private static final long MAX_BYTES = 128L << 20;
    private static final int MAX_NODES = 500_000;
    private static final String KEY = "viaromana:path_graph";
    private static final Set<ServerLevel> IMPORTED = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>()));

    private record ParsedNode(Node node, long[] rawConnections, Map<RecordType<?>, Object> records) {}

    public static Optional<PathGraph> load(ServerLevel level) {
        var server = level.getServer();
        Path root = server.getWorldPath(LevelResource.ROOT);
        Path file = DimensionType.getStorageFolder(level.dimension(), root)
                .resolve("data/dataanchor_saved_tracked_data.dat");
        try {
            Optional<PathGraph> imported = read(file);
            if (imported.isEmpty() && level.dimension().equals(Level.OVERWORLD)) {
                file = root.resolve("data/viaromana_paths.dat");
                imported = readSavedData(file);
            }
            if (imported.isPresent() && imported.get().size() > 0) {
                ViaRomana.LOGGER.info("Imported {} Via Romana 2.x path nodes from {}", imported.get().size(), file);
                IMPORTED.add(level);
            }
            return imported;
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("Could not import legacy paths from " + file, exception);
        }
    }

    public static boolean consumeImported(ServerLevel level) {
        return IMPORTED.remove(level);
    }

    public static Optional<PathGraph> read(Path file) throws IOException {
        return readData(file).filter(data -> data.contains(KEY))
                .map(data -> decode(NbtCompat.getCompound(data, KEY)));
    }

    public static Optional<PathGraph> readSavedData(Path file) throws IOException {
        return readData(file).map(LegacyPathData::decode);
    }

    private static Optional<CompoundTag> readData(Path file) throws IOException {
        if (Files.notExists(file)) return Optional.empty();
        try (var source = Files.newInputStream(file);
                var gzip = new GZIPInputStream(source);
                var input = new DataInputStream(ByteStreams.limit(gzip, MAX_BYTES + 1))) {
            CompoundTag root = NbtStreams.readCompound(input, MAX_BYTES);
            if (input.read() != -1 || !(root.get("data") instanceof CompoundTag data)) {
                throw new IOException("Invalid legacy saved data: " + file);
            }
            return Optional.of(data);
        }
    }

    public static PathGraph decode(CompoundTag tag) {
        if (!(tag.get("nodes") instanceof ListTag list) || list.size() > MAX_NODES) {
            throw new IllegalArgumentException("Missing legacy node list or more than " + MAX_NODES + " nodes");
        }
        Map<Long, ParsedNode> parsed = new LinkedHashMap<>();
        Set<Long> signs = new HashSet<>();
        for (Tag raw : list) {
            if (!(raw instanceof CompoundTag nodeTag) || !(nodeTag.get("pos") instanceof LongTag)) {
                ViaRomana.LOGGER.warn("Skipping legacy path node without a long position");
                continue;
            }
            long position = NbtCompat.getLong(nodeTag, "pos", 0);
            if (position == 0L || parsed.containsKey(position)) {
                ViaRomana.LOGGER.warn("Skipping zero or duplicate legacy path position {}", position);
                continue;
            }
            float quality = NbtCompat.getFloat(nodeTag, "quality", 1);
            Node node = new Node(position, Float.isFinite(quality) ? Math.max(0, Math.min(1, quality)) : 1);
            Map<RecordType<?>, Object> records = new HashMap<>();
            if (nodeTag.contains("destination")) {
                DestinationMetadata metadata = destination(NbtCompat.getCompound(nodeTag, "destination"), position);
                if (metadata != null) {
                    if (signs.add(metadata.signPos())) {
                        records.put(PathNetwork.DESTINATION, metadata);
                    } else {
                        ViaRomana.LOGGER.warn("Skipping duplicate legacy sign {} on node {}", metadata.signPos(), position);
                    }
                }
            }
            parsed.put(position, new ParsedNode(node, NbtCompat.getLongArray(nodeTag, "connections"), records));
        }

        List<GraphSnapshot.Entry<Node>> entries = buildEntries(parsed);
        PathGraph graph = new PathGraph();
        graph.apply(true, List.of(), graph.reconstructComponents(entries));
        return graph;
    }

    private static List<GraphSnapshot.Entry<Node>> buildEntries(Map<Long, ParsedNode> parsed) {
        Map<Long, Set<Long>> adjacency = new LinkedHashMap<>(parsed.size());
        parsed.forEach((position, entry) -> {
            Set<Long> neighbors = new LinkedHashSet<>();
            for (long neighbor : entry.rawConnections()) {
                if (neighbor == position || !parsed.containsKey(neighbor)) {
                    ViaRomana.LOGGER.warn("Skipping invalid legacy path edge {} -> {}", position, neighbor);
                } else {
                    neighbors.add(neighbor);
                }
            }
            adjacency.put(position, neighbors);
        });
        adjacency.forEach((position, neighbors) -> {
            for (long neighbor : neighbors) {
                if (adjacency.get(neighbor).add(position)) {
                    ViaRomana.LOGGER.warn("Restored missing legacy path edge {} -> {}", neighbor, position);
                }
            }
        });
        List<GraphSnapshot.Entry<Node>> entries = new ArrayList<>(parsed.size());
        parsed.forEach((position, entry) -> entries.add(new GraphSnapshot.Entry<>(
                entry.node(), adjacency.get(position).stream().mapToLong(Long::longValue).toArray(), entry.records())));
        return entries;
    }

    private static DestinationMetadata destination(CompoundTag tag, long position) {
        DestinationLinkType link = switch (NbtCompat.getString(tag, "linkType", "NONE")) {
            case "ACCESS" -> DestinationLinkType.ACCESS;
            case "DESTINATION" -> DestinationLinkType.DESTINATION;
            case "PRIVATE" -> DestinationLinkType.PRIVATE;
            default -> DestinationLinkType.NONE;
        };
        if (!(tag.get("signPos") instanceof LongTag) || !link.selectable()) {
            ViaRomana.LOGGER.warn("Skipping invalid legacy destination on node {}", position);
            return null;
        }
        UUID owner = link.requiresOwner() ? NbtCompat.getUUID(tag, "owner") : null;
        if (link == DestinationLinkType.PRIVATE && owner == null) {
            ViaRomana.LOGGER.warn("Keeping ownerless private destination on node {} inaccessible", position);
        }
        String name = ServerRequestValidator.sanitizeName(NbtCompat.getString(tag, "name", ""), 64);
        if (name.isBlank()) name = "Unknown";
        String icon = NbtCompat.getString(tag, "icon", "SIGNPOST");
        DestinationIcon selected = switch (icon) {
            case "HOUSE", "SHOP", "TOWER", "CAVE", "CROP", "PORTAL", "BOOK" ->
                DestinationIcon.byKey(RegistryCompat.getLocation("via_romana:" + icon.toLowerCase(Locale.ROOT)));
            default -> DestinationIcon.SIGNPOST;
        };
        return new DestinationMetadata(
                NbtCompat.getLong(tag, "signPos", 0), owner,
                new DestinationSettings(link, name, selected, null, null));
    }

    private LegacyPathData() {}
}
