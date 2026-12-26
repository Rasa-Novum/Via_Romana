package net.rasanovum.viaromana.path;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

public record ScopeNetwork(
        UUID id,
        BoundingBox bounds,
        Collection<Long> nodes) {

    public ScopeNetwork {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(nodes, "nodes");
        nodes = List.copyOf(nodes);
    }

    public static BoundingBox fromPacked(Collection<Long> nodePositions) {
        if (nodePositions.isEmpty()) return new BoundingBox(0, 0, 0, 0, 0, 0);
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long packed : nodePositions) {
            int x = BlockPos.getX(packed);
            int y = BlockPos.getY(packed);
            int z = BlockPos.getZ(packed);
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
            maxZ = Math.max(maxZ, z);
        }
        return new BoundingBox(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public static BlockPos calculateCenter(Collection<Long> nodes) {
        if (nodes.isEmpty()) return BlockPos.ZERO;
        long sumX = 0, sumY = 0, sumZ = 0;
        for (long packed : nodes) {
            sumX += BlockPos.getX(packed);
            sumY += BlockPos.getY(packed);
            sumZ += BlockPos.getZ(packed);
        }
        int count = nodes.size();
        return new BlockPos((int) (sumX / count), (int) (sumY / count), (int) (sumZ / count));
    }
}
