package net.rasanovum.cartography.map;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

public record MapArea(
        ResourceKey<Level> dimension, UUID id, int worldMinX, int worldMinZ, int worldMaxX, int worldMaxZ) {
    public MapArea {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(id, "id");
        if (worldMinX > worldMaxX || worldMinZ > worldMaxZ) {
            throw new IllegalArgumentException("Invalid map bounds");
        }
    }

    public MapArea(
            ResourceKey<Level> dimension, int worldMinX, int worldMinZ, int worldMaxX, int worldMaxZ) {
        this(
                dimension,
                new UUID(
                        (((long) worldMinX) << 32) ^ (worldMinZ & 0xFFFFFFFFL),
                        (((long) worldMaxX) << 32) ^ (worldMaxZ & 0xFFFFFFFFL)),
                worldMinX,
                worldMinZ,
                worldMaxX,
                worldMaxZ);
    }

    public static MapArea world(ResourceKey<Level> dimension) {
        return new MapArea(dimension, -30_000_000, -30_000_000, 29_999_999, 29_999_999);
    }

    public int worldWidth() {
        return Math.toIntExact((long) worldMaxX - worldMinX + 1);
    }

    public int worldHeight() {
        return Math.toIntExact((long) worldMaxZ - worldMinZ + 1);
    }

    public MapCoverage coverage() {
        return MapCoverage.of(worldMinX, worldMinZ, worldMaxX, worldMaxZ);
    }

    public long tileSeed() {
        return (long) new BlockPos(worldMinX, 0, worldMinZ).hashCode() * 31L
                + new BlockPos(worldMaxX, 0, worldMaxZ).hashCode();
    }
}
