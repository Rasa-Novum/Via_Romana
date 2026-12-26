package net.rasanovum.viaromana.api.group;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.nexus.minecraft.BufferCodec;
import net.rasanovum.rosetta.nbt.NbtCompat;
import net.rasanovum.rosetta.network.PacketCollections;

public record GroupTerritory(int color, List<Polygon> polygons) {
    public static final int MAX_POLYGONS = 32;
    public static final int MAX_VERTICES_PER_POLYGON = 512;
    public static final int DEFAULT_COLOR = 0xFF6B3E26;

    public record Point2D(int x, int z) {}

    public record Polygon(List<Point2D> vertices) {
        public Polygon {
            Objects.requireNonNull(vertices, "vertices");
            if (vertices.size() < 3) throw new IllegalArgumentException("Polygon requires at least 3 vertices");
            if (vertices.size() > MAX_VERTICES_PER_POLYGON) {
                throw new IllegalArgumentException(
                        "Polygon exceeds maximum vertex limit of " + MAX_VERTICES_PER_POLYGON);
            }
            vertices = List.copyOf(vertices);
        }

        public boolean contains(int x, int z) {
            boolean inside = false;
            int count = vertices.size();
            for (int i = 0, j = count - 1; i < count; j = i++) {
                Point2D vi = vertices.get(i);
                Point2D vj = vertices.get(j);
                if ((vi.z() > z) != (vj.z() > z)) {
                    double intersectX = (double) (vj.x() - vi.x()) * (z - vi.z()) / (double) (vj.z() - vi.z()) + vi.x();
                    if (x < intersectX) inside = !inside;
                }
            }
            return inside;
        }

    }

    public static final BufferCodec<GroupTerritory> CODEC = new BufferCodec<>(
            (buffer, territory) -> {
                buffer.writeInt(territory.color());
                PacketCollections.write(buffer, territory.polygons(), (out, polygon) ->
                        PacketCollections.write(out, polygon.vertices(), (vOut, point) -> {
                            vOut.writeVarInt(point.x());
                            vOut.writeVarInt(point.z());
                        }));
            },
            buffer -> {
                int color = buffer.readInt();
                List<Polygon> polygons = PacketCollections.read(buffer, MAX_POLYGONS, in ->
                        new Polygon(PacketCollections.read(
                                in, MAX_VERTICES_PER_POLYGON, vIn -> new Point2D(vIn.readVarInt(), vIn.readVarInt()))));
                return new GroupTerritory(color, polygons);
            });

    public GroupTerritory {
        Objects.requireNonNull(polygons, "polygons");
        if (polygons.size() > MAX_POLYGONS) {
            throw new IllegalArgumentException("Territory exceeds maximum polygon limit of " + MAX_POLYGONS);
        }
        polygons = List.copyOf(polygons);
    }

    public boolean contains(int x, int z) {
        for (Polygon polygon : polygons) {
            if (polygon.contains(x, z)) return true;
        }
        return false;
    }

    public BoundingBox bounds() {
        if (polygons.isEmpty()) return new BoundingBox(0, 0, 0, 0, 0, 0);
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (Polygon polygon : polygons) {
            for (Point2D vertex : polygon.vertices()) {
                minX = Math.min(minX, vertex.x());
                minZ = Math.min(minZ, vertex.z());
                maxX = Math.max(maxX, vertex.x());
                maxZ = Math.max(maxZ, vertex.z());
            }
        }
        return new BoundingBox(minX, 0, minZ, maxX, 0, maxZ);
    }

    public long boundingArea() {
        if (polygons.isEmpty()) return Long.MAX_VALUE;
        return boundingArea(bounds());
    }

    public static long boundingArea(BoundingBox box) {
        return Math.max(1L, (long) box.maxX() - box.minX() + 1L)
                * Math.max(1L, (long) box.maxZ() - box.minZ() + 1L);
    }

    public CompoundTag toNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("color", color);
        ListTag list = new ListTag();
        for (Polygon polygon : polygons) {
            int[] packed = new int[polygon.vertices().size() * 2];
            int idx = 0;
            for (Point2D vertex : polygon.vertices()) {
                packed[idx++] = vertex.x();
                packed[idx++] = vertex.z();
            }
            list.add(new IntArrayTag(packed));
        }
        tag.put("polygons", list);
        return tag;
    }

    public static GroupTerritory fromNbt(CompoundTag tag) {
        int color = NbtCompat.getInt(tag, "color", DEFAULT_COLOR);
        ListTag rawList = NbtCompat.getList(tag, "polygons", 11);
        List<Polygon> polygons = new ArrayList<>();
        int count = Math.min(rawList.size(), MAX_POLYGONS);
        for (int i = 0; i < count; i++) {
            if (!(rawList.get(i) instanceof IntArrayTag arrayTag)) continue;
            int[] coords = arrayTag.getAsIntArray();
            int vertexCount = Math.min(coords.length / 2, MAX_VERTICES_PER_POLYGON);
            if (vertexCount < 3) continue;
            List<Point2D> vertices = new ArrayList<>(vertexCount);
            for (int v = 0; v < vertexCount; v++) {
                vertices.add(new Point2D(coords[v * 2], coords[v * 2 + 1]));
            }
            polygons.add(new Polygon(vertices));
        }
        return polygons.isEmpty() ? null : new GroupTerritory(color, polygons);
    }

}
