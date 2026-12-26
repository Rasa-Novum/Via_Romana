package net.rasanovum.viaromana.util;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.api.charting.ChartingApi;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.tags.TagGenerator;

public class PathUtils {
    public static float calculateNodeDistance(Entity entity) {
        if (!(entity instanceof Player player)) return 0;

        BlockPos lastNodePos = ClientGraphContext.getInstance().getCharting().lastNodePos();
        if (lastNodePos == null) return 0;

        double dx = player.getX() - lastNodePos.getX();
        double dy = player.getY() - lastNodePos.getY();
        double dz = player.getZ() - lastNodePos.getZ();
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public static boolean isBlockValidPath(LevelAccessor world, BlockPos targetBlock) {
        return isBlockValidPath(world.getBlockState(targetBlock));
    }

    public static boolean isBlockValidPath(BlockState blockState) {
        return blockState != null && blockState.is(TagGenerator.PATH_BLOCK_TAG);
    }

    public static int infrastructureAreaBlocks() {
        return infrastructureAreaBlocks(Math.max(0, ViaRomanaConfig.infrastructure_check_radius));
    }

    private static int infrastructureAreaBlocks(int radius) {
        int width = radius * 2 + 1;
        return width * width;
    }

    public static int requiredInfrastructureBlocks() {
        return (int) Math.ceil(ViaRomanaConfig.path_quality_threshold * infrastructureAreaBlocks());
    }

    public static Component insufficientInfrastructureMessage(float quality) {
        return Component.translatable(
                "gui.viaromana.infrastructure_insufficient",
                Math.round(quality * infrastructureAreaBlocks()),
                requiredInfrastructureBlocks());
    }

    public static double linkRange() {
        return Math.max(1.0D, ViaRomanaConfig.node_utility_distance * 2.0D);
    }

    public static double maxChartSegmentDistance() {
        return Math.max(32.0D, ViaRomanaConfig.node_distance_maximum * 4.0D);
    }

    public static boolean isWithinChartReach(Entity entity, BlockPos pos) {
        if (entity == null || pos == null) return false;
        double maxDistance = maxChartSegmentDistance();
        return entity.distanceToSqr(Vec3.atCenterOf(pos)) <= maxDistance * maxDistance;
    }

    public static boolean isInvalidDimension(Level level) {
        if (level == null || ViaRomanaConfig.invalid_dimensions.isEmpty()) return false;
        String dimensionId = RegistryCompat.keyLocation(level.dimension()).toString();
        for (String entry : ViaRomanaConfig.invalid_dimensions) {
            if (entry != null && !entry.isBlank() && dimensionId.contains(entry.trim())) return true;
        }
        return false;
    }

    public static float calculateInfrastructureQuality(LevelAccessor world, Entity entity) {
        return entity == null ? 0 : calculateInfrastructureQuality(world, entity.blockPosition());
    }

    public static boolean hasInsufficientInfrastructure(Level level, BlockPos pos, float minimumQuality) {
        return minimumQuality > 0 && infrastructureLoaded(level, pos)
                && calculateInfrastructureQuality(level, pos) < minimumQuality;
    }

    public static boolean infrastructureLoaded(Level level, BlockPos pos) {
        int radius = Math.max(0, ViaRomanaConfig.infrastructure_check_radius);
        return level.hasChunksAt(pos.offset(-radius, -radius, -radius), pos.offset(radius, radius, radius));
    }

    public static float calculateInfrastructureQuality(LevelAccessor world, BlockPos center) {
        if (world instanceof Level level && ChartingApi.supportsSurface(level, center)) return 1.0F;
        float quality = sliceInfrastructureQuality(world, center);
        if (quality >= 1.0F) return quality;
        BlockPos.MutableBlockPos surface = findSurface(world, center);
        if (surface != null && !surface.equals(center)) {
            quality = Math.max(quality, sliceInfrastructureQuality(world, surface));
        }
        return quality;
    }

    private static float sliceInfrastructureQuality(LevelAccessor world, BlockPos center) {
        BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();
        int surfaceY = center.getY();
        int checkRadius = Math.max(0, ViaRomanaConfig.infrastructure_check_radius);
        int pathQuality = 0;
        int entityX = center.getX();
        int entityZ = center.getZ();

        for (int dx = -checkRadius; dx <= checkRadius; dx++) {
            for (int dz = -checkRadius; dz <= checkRadius; dz++) {
                for (int dy = -checkRadius; dy <= checkRadius; dy++) {
                    mutablePos.set(entityX + dx, surfaceY + dy, entityZ + dz);
                    if (isBlockValidPath(world, mutablePos)) {
                        pathQuality++;
                        break;
                    }
                }
            }
        }

        return (float) pathQuality / infrastructureAreaBlocks(checkRadius);
    }

    private static BlockPos.MutableBlockPos findSurface(LevelAccessor world, BlockPos origin) {
        BlockPos.MutableBlockPos surface = origin.mutable();
        int startY = surface.getY();
        while (world.isEmptyBlock(surface) && !isBlockValidPath(world, surface)) {
            surface.setY(surface.getY() - 1);
            if (startY - surface.getY() >= 4) {
                return null;
            }
        }
        return surface;
    }
}
