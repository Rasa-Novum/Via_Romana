package net.rasanovum.viaromana.path;

import it.unimi.dsi.fastutil.longs.LongImmutableList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongIterators;
import java.util.Collection;
import java.util.IntSummaryStatistics;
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
        if (!(nodes instanceof LongImmutableList)) nodes = List.copyOf(nodes);
    }

    public static BoundingBox fromPacked(Collection<Long> nodePositions) {
        var stats = new PositionStats();
        for (LongIterator it = LongIterators.asLongIterator(nodePositions.iterator()); it.hasNext();) {
            long pos = it.nextLong();
            stats.add(BlockPos.getX(pos), BlockPos.getY(pos), BlockPos.getZ(pos));
        }
        return stats.bounds();
    }

    public static final class PositionStats {
        private final IntSummaryStatistics x = new IntSummaryStatistics();
        private final IntSummaryStatistics y = new IntSummaryStatistics();
        private final IntSummaryStatistics z = new IntSummaryStatistics();

        public void add(BlockPos pos) { add(pos.getX(), pos.getY(), pos.getZ()); }

        private void add(int px, int py, int pz) {
            x.accept(px);
            y.accept(py);
            z.accept(pz);
        }

        public BoundingBox bounds() {
            if (x.getCount() == 0) return new BoundingBox(0, 0, 0, 0, 0, 0);
            return new BoundingBox(x.getMin(), y.getMin(), z.getMin(), x.getMax(), y.getMax(), z.getMax());
        }

        public BlockPos center() {
            return new BlockPos((int) x.getAverage(), (int) y.getAverage(), (int) z.getAverage());
        }
    }
}
