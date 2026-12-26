import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.rasanovum.viaromana.client.render.RenderUtil;
import net.rasanovum.viaromana.util.PathUtils;

/** Compare scalar selection with the prior list/minimum algorithm using real block and fluid shapes. */
public final class RenderHeightTest {
    private static final class Column implements BlockGetter {
        final Map<Integer, BlockState> states = new HashMap<>();
        public BlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos.getY(), Blocks.AIR.defaultBlockState()); }
        public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        public int getHeight() { return 384; }
        public int getMinBuildHeight() { return -64; }
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Column column = new Column();
        BlockPos origin = BlockPos.ZERO;
        column.states.put(-1, Blocks.STONE.defaultBlockState());
        column.states.put(1, Blocks.STONE.defaultBlockState());
        check(RenderUtil.findSuitableYPosition(column, origin, 0.25f, 5, 5) == 0.25, "Equal-distance surfaces retain the lower first match");
        List<BlockState> states = List.of(Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState(),
                Blocks.OAK_SLAB.defaultBlockState(), Blocks.WATER.defaultBlockState(), Blocks.SNOW.defaultBlockState());
        Random random = new Random(4127);
        for (int trial = 0; trial < 512; trial++) {
            column.states.clear();
            for (int y = -7; y <= 7; y++) {
                column.states.put(y, states.get(random.nextInt(states.size())));
            }
            for (float offset : new float[] {0, 0.25f, 0.875f}) {
                double expected = reference(column, origin, offset, 5, 5);
                double actual = RenderUtil.findSuitableYPosition(column, origin, offset, 5, 5);
                check(Double.compare(expected, actual) == 0, "Surface/water selection changed at trial " + trial + "/" + offset);
            }
        }
        System.out.println("RenderHeightTest passed: 1536 real-shape comparisons and equal-distance selection");
    }

    private static double reference(BlockGetter level, BlockPos pos, float offsetY, int maxUp, int maxDown) {
        BlockPos belowSource = pos.below();
        BlockState belowSourceState = level.getBlockState(belowSource);
        VoxelShape belowSourceShape = belowSourceState.getCollisionShape(level, belowSource, CollisionContext.empty());
        double sourceSurfaceY = belowSourceShape.isEmpty() ? pos.getY() : belowSource.getY() + belowSourceShape.max(Direction.Axis.Y);
        List<Double> valid = new ArrayList<>();
        List<Double> water = new ArrayList<>();
        for (int yOffset = -maxDown; yOffset <= maxUp; yOffset++) {
            BlockPos checkPos = pos.offset(0, yOffset, 0);
            BlockState state = level.getBlockState(checkPos);
            VoxelShape shape = state.getCollisionShape(level, checkPos, CollisionContext.empty());
            FluidState fluid = state.getFluidState();
            BlockPos above = checkPos.above();
            BlockState aboveState = level.getBlockState(above);
            VoxelShape aboveShape = aboveState.getCollisionShape(level, above, CollisionContext.empty());
            if (shape.isEmpty() && fluid.is(FluidTags.WATER) && !aboveState.getFluidState().is(FluidTags.WATER) && aboveShape.isEmpty()) {
                double y = checkPos.getY() + fluid.getHeight(level, checkPos) + offsetY;
                water.add(y);
                valid.add(y);
            }
            if ((!shape.isEmpty() || !state.isAir() && PathUtils.isBlockValidPath(state))
                    && aboveShape.isEmpty() && !aboveState.getFluidState().is(FluidTags.WATER)
                    && (aboveState.isAir() || !PathUtils.isBlockValidPath(aboveState))) {
                valid.add((shape.isEmpty() ? checkPos.getY() + 1.0 : checkPos.getY() + shape.max(Direction.Axis.Y)) + offsetY);
            }
        }
        BlockState source = level.getBlockState(pos);
        boolean sourceHasCollision = !source.getCollisionShape(level, pos, CollisionContext.empty()).isEmpty();
        boolean onWater = !sourceHasCollision && (
                belowSourceShape.isEmpty() && belowSourceState.getFluidState().is(FluidTags.WATER)
                        || source.getFluidState().is(FluidTags.WATER));
        if (onWater && !water.isEmpty()) {
            return water.stream().min(Comparator.comparingDouble(y -> Math.abs(y - (pos.getY() + offsetY)))).orElseThrow();
        }
        double target = sourceSurfaceY + offsetY + 1.0;
        return valid.stream().min(Comparator.comparingDouble(y -> Math.abs(y - target))).orElse(sourceSurfaceY + offsetY);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
