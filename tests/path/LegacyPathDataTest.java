import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.rasanovum.nexus.NetworkGraph;
import net.rasanovum.viaromana.migration.LegacyPathData;
import net.rasanovum.viaromana.path.*;

/** Fixtures match the 2.x Node serializer and Data Anchor SavedData envelope. */
public final class LegacyPathDataTest {
    public static void run() {
        try {
            CompoundTag legacy = new CompoundTag();
            ListTag nodes = new ListTag();
            CompoundTag first = node(100, new long[]{ 200 });
            first.putByte("clearance", (byte) 255);
            CompoundTag destination = new CompoundTag();
            UUID owner = new UUID(1, 2);
            destination.putString("linkType", "PRIVATE");
            destination.putString("name", "Old home");
            destination.putString("icon", "HOUSE");
            destination.putLong("signPos", 101);
            destination.putLong("teleportPos", 999);
            destination.putUUID("owner", owner);
            first.put("destination", destination);
            nodes.add(first);
            CompoundTag second = node(200, new long[]{ 100 });
            second.putFloat("quality", 0.5F);
            second.putFloat("clearance", 2.6F);
            nodes.add(second);
            nodes.add(node(300, new long[0]));
            legacy.put("nodes", nodes);

            CompoundTag data = new CompoundTag();
            data.put("viaromana:path_graph", legacy);
            CompoundTag map = new CompoundTag();
            map.putByteArray("pixels", new byte[1024 * 1024]);
            data.put("viaromana:chunk_pixels", map);
            data.put("viaromana:chunk_corners", map);
            CompoundTag root = new CompoundTag();
            root.put("data", data);
            var file = Files.createTempFile("legacy-path-", ".dat");
            try {
                NbtIo.writeCompressed(root, file);
                byte[] original = Files.readAllBytes(file);
                PathGraph graph = LegacyPathData.read(file).orElseThrow();
                require(graph.size() == 3 && graph.components().size() == 2, "component structure changed");
                require(graph.findPath(100, 200).size() == 2, "route lost");
                require(graph.component(100).id().equals(
                        NetworkGraph.canonicalComponentId(PathNetwork.DEFINITION.id(), List.of(100L, 200L))),
                        "legacy component ID changed");
                require(graph.node(100).orElseThrow().getQuality() == 1, "legacy default quality lost");
                require(graph.node(200).orElseThrow().getQuality() == 0.5F, "float quality lost");
                DestinationMetadata restored = graph.getDestination(100).orElseThrow();
                require(restored.privateOwner().equals(owner), "private owner lost");
                require(!restored.isAccessibleBy(new UUID(3, 4)), "private destination became public");
                require(restored.settings().icon() == DestinationIcon.HOUSE, "icon lost");
                require(restored.settings().name().equals("Old home"), "name lost");
                require(restored.settings().directTarget() == null, "unused teleportPos became direct target");
                require(
                        graph.getNodeBySignPos(BlockPos.of(101))
                                .isPresent(),
                        "sign index lost");
                require(graph.records().get(100, PathNetwork.OWNER).isEmpty(), "invented path ownership");
                PathGraph saved = new PathGraph();
                PathNetwork.TYPE.codec().load(saved, PathNetwork.TYPE.codec().save(graph, new CompoundTag()));
                require(saved.getDestination(100).orElseThrow().equals(restored), "current format lost destination");
                require(saved.findPath(100, 200).size() == 2, "current format lost route");
                require(java.util.Arrays.equals(original, Files.readAllBytes(file)), "legacy source was modified");
                data.remove("viaromana:path_graph");
                NbtIo.writeCompressed(root, file);
                require(LegacyPathData.read(file).isEmpty(), "map-only save imported paths");
                root.put("data", legacy);
                NbtIo.writeCompressed(root, file);
                require(LegacyPathData.read(file).isEmpty(), "2.0.x graph mistaken for Data Anchor");
                PathGraph direct = LegacyPathData.readSavedData(file).orElseThrow();
                require(direct.findPath(100, 200).size() == 2, "2.0.x route lost");
                require(direct.getDestination(100).orElseThrow().equals(restored), "2.0.x destination lost");

                Files.write(file, new byte[]{ 1, 2, 3 });
                try {
                    LegacyPathData.read(file);
                    throw new AssertionError("Accepted corrupt compressed data");
                } catch (IOException expected) {
                    // The level loader catches and logs this failure.
                }
            } finally {
                Files.deleteIfExists(file);
            }
            first.putLongArray("connections", new long[]{ 100, 200, 300, 400 });
            second.put("destination", destination.copy());
            PathGraph repaired = LegacyPathData.decode(legacy);
            require(repaired.size() == 3 && repaired.components().size() == 1, "valid components were lost");
            var connections = repaired.node(100).orElseThrow().getConnectedNodes();
            require(connections.size() == 2 && connections.containsAll(List.of(200L, 300L)), "invalid legacy edges survived");
            require(repaired.node(300).orElseThrow().getConnectedNodes().contains(100L), "reverse edge missing");
            require(repaired.getDestination(100).isPresent() && repaired.getDestination(200).isEmpty(),
                    "duplicate legacy sign link survived");
            rejects(() -> LegacyPathData.decode(new CompoundTag()));
            dirtyNodes();
            linkTypesAndEmptyGraph();
            System.out.println(
                    "LegacyPathDataTest passed: 2.x file import, routes, metadata, maps excluded, source intact, malformed input");
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    private static void dirtyNodes() {
        CompoundTag tag = new CompoundTag();
        ListTag nodes = new ListTag();
        tag.put("nodes", nodes);
        nodes.add(new CompoundTag());
        nodes.add(node(BlockPos.ZERO.asLong(), new long[0]));
        float[] quality = { Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1, 2, 0.25F };
        float[] expected = { 1, 1, 1, 0, 1, 0.25F };
        for (int i = 0; i < quality.length; i++) {
            CompoundTag node = node(i + 1, new long[0]);
            node.putFloat("quality", quality[i]);
            nodes.add(node);
        }
        nodes.add(node(quality.length, new long[0]));
        PathGraph graph = LegacyPathData.decode(tag);
        require(graph.size() == quality.length && graph.node(0).isEmpty(), "invalid node survived");
        for (int i = 0; i < quality.length; i++) {
            require(graph.node(i + 1).orElseThrow().getQuality() == expected[i], "wrong quality for " + quality[i]);
        }
    }

    private static void linkTypesAndEmptyGraph() {
        CompoundTag tag = new CompoundTag();
        tag.put("nodes", new ListTag());
        require(LegacyPathData.decode(tag).size() == 0, "empty legacy graph rejected");
        String[] names = { "NONE", "ACCESS", "DESTINATION", "PRIVATE", "UNKNOWN" };
        DestinationLinkType[] types = {
                DestinationLinkType.NONE,
                DestinationLinkType.ACCESS,
                DestinationLinkType.DESTINATION,
                DestinationLinkType.PRIVATE,
                DestinationLinkType.NONE
        };
        for (int i = 0; i < names.length; i++) {
            CompoundTag node = node(123, new long[0]);
            CompoundTag destination = new CompoundTag();
            destination.putString("linkType", names[i]);
            destination.putString("icon", "UNKNOWN");
            node.put("destination", destination);
            ListTag nodes = new ListTag();
            nodes.add(node);
            tag.put("nodes", nodes);
            require(LegacyPathData.decode(tag).getDestination(123).isEmpty(), "missing sign became a destination");
            destination.putLong("signPos", 124);
            destination.putString("name", "   ");
            if (types[i] == DestinationLinkType.NONE) {
                require(LegacyPathData.decode(tag).getDestination(123).isEmpty(), "invalid link survived");
                continue;
            }
            DestinationMetadata restored = LegacyPathData.decode(tag).getDestination(123).orElseThrow();
            require(restored.settings().linkType() == types[i], "legacy link type changed");
            if (types[i] == DestinationLinkType.PRIVATE) {
                require(!restored.isAccessibleBy(UUID.randomUUID()), "ownerless private legacy destination exposed");
            }
            require(restored.settings().name().equals("Unknown"), "default name changed");
            require(restored.settings().icon() == DestinationIcon.SIGNPOST, "fallback icon changed");
            destination.putString("name", "  " + "a".repeat(80));
            destination.putUUID("owner", new UUID(7, 8));
            DestinationMetadata updated = LegacyPathData.decode(tag).getDestination(123).orElseThrow();
            require(updated.settings().name().equals("a".repeat(64)),
                    "legacy name was not trimmed and limited");
            require(updated.settings().linkType().requiresOwner()
                    ? new UUID(7, 8).equals(updated.privateOwner())
                    : updated.privateOwner() == null,
                    "stray owner survived on non-private destination");
        }
    }

    private static CompoundTag node(long position, long[] connections) {
        CompoundTag tag = new CompoundTag();
        tag.putLong("pos", position);
        tag.putLongArray("connections", connections);
        return tag;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void rejects(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Accepted invalid legacy data");
    }
}
