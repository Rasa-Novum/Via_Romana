import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

import static net.rasanovum.cartography.map.terrain.TerrainPyramid.*;

/** Compare incremental edits with a cold rebuild and the serialized region summary. */
final class TerrainHierarchyTest {
    public static void main(String[] args) {
        var random = new Random(312);
        var black = Sum.sample(new Sample(0, false, 0), 256, false);
        var chunks = new Cell[1024];
        Arrays.fill(chunks, Cell.EMPTY);
        var region = new RegionMip(index -> chunks[index]);
        for (int batch = 0; batch < 50; batch++) {
            for (int n = 0; n < 16; n++) {
                int index = random.nextInt(chunks.length);
                var sample = new Sample(random.nextInt(1 << 24), random.nextBoolean(), random.nextInt(16));
                chunks[index] = random.nextBoolean() ? new Cell(black, Sum.sample(sample, 256, true)) : Cell.EMPTY;
                region.set(index, chunks[index]);
            }
            var restored = new RegionMip(index -> chunks[index]);
            byte[] summary = region.summary();
            assert summary.length == RegionMip.SUMMARY_BYTES && Arrays.equals(summary, restored.summary());
            var buffer = ByteBuffer.wrap(summary);
            for (int level = CHUNK_LEVEL; level <= REGION_LEVEL; level++) {
                int edge = 1 << (REGION_LEVEL - level);
                for (int z = 0; z < edge; z++) {
                    for (int x = 0; x < edge; x++) {
                        var actual = region.get(x, z, level);
                        assert actual.equals(restored.get(x, z, level));
                        if (level == CHUNK_LEVEL) assert actual.equals(chunks[z * 32 + x]);
                        if (level >= REGION_LEVEL - 2) assert actual.equals(RegionMip.summary(buffer, x, z, level));
                    }
                }
            }
            for (int i = 0; i < chunks.length; i++) region.set(i, chunks[i]);
            assert Arrays.equals(summary, region.summary()) : "Identical updates changed the summary";
        }
        for (int i = 0; i < chunks.length; i++) region.set(i, Cell.EMPTY);
        assert region.get(0, 0, REGION_LEVEL).equals(Cell.EMPTY);
        assert Arrays.equals(region.summary(), new byte[RegionMip.SUMMARY_BYTES]);
        System.out.println("TerrainHierarchyTest passed: incremental edits, cold rebuild, summary, no-ops and removal");
    }
}
