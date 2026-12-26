package net.rasanovum.viaromana.client.render;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.rosetta.util.ClientCompat;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.rasanovum.rosetta.client.render.GeometryBuffers;
import net.rasanovum.viaromana.ViaRomanaClientEntrypoint;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.util.PathUtils;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
//? if <1.21
/*import org.joml.Matrix4f;*/

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class InvalidBlockRenderer {
    private static final float OVERLAY_OPACITY = 0.4f;
    private static final ResourceLocation BARRIER_TEXTURE = RegistryCompat.getLocation("minecraft:textures/item/barrier.png");

    public static void renderInfrastructureBlocks(PoseStack poseStack, Level level, Player player, Frustum frustum) {
        int radius = ViaRomanaConfig.infrastructure_check_radius;
        if (radius <= 0) {
            return;
        }
        if (!NodeRenderer.isChartingVisible(player)) {
            return;
        }

        Camera camera = ClientCompat.mainCamera(Minecraft.getInstance());
        Vec3 cameraPos = ClientCompat.cameraPosition(camera);
        GeometryBuffers bufferSource = ViaRomanaClientEntrypoint.worldBuffers();
        RenderType renderType = RenderUtil.CustomRenderTypes.beaconBeamNoCull(BARRIER_TEXTURE);
        VertexConsumer consumer = bufferSource.getBuffer(renderType);
        PoseStack.Pose pose = poseStack.last();

        BlockPos center = player.blockPosition();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos above = new BlockPos.MutableBlockPos();
        double maxDistance = Math.sqrt(3.0) * radius;
        int renderRadius = Math.min(radius, (int) PathSceneManager.RENDER_DISTANCE);
        double renderDistanceSquared = PathSceneManager.RENDER_DISTANCE * PathSceneManager.RENDER_DISTANCE;
        for (int x = -renderRadius; x <= renderRadius; x++) {
            for (int z = -renderRadius; z <= renderRadius; z++) {
                for (int y = -renderRadius; y <= renderRadius; y++) {
                    pos.set(center.getX() + x, center.getY() + y, center.getZ() + z);
                    double distanceSquared = (double) x * x + (double) y * y + (double) z * z;
                    if (distanceSquared > renderDistanceSquared) {
                        continue;
                    }
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir() || PathUtils.isBlockValidPath(state)) {
                        continue;
                    }
                    above.set(pos.getX(), pos.getY() + 1, pos.getZ());
                    BlockState aboveState = level.getBlockState(above);
                    if (!aboveState.isAir() && aboveState.isCollisionShapeFullBlock(level, above)) {
                        continue;
                    }
                    VoxelShape shape = state.getCollisionShape(level, pos);
                    if (shape.isEmpty()) {
                        continue;
                    }

                    double topY = pos.getY() + shape.bounds().maxY + 0.06;
                    if (frustum != null && !frustum.isVisible(new AABB(
                            pos.getX(), topY - 0.01, pos.getZ(), pos.getX() + 1.0, topY + 0.01, pos.getZ() + 1.0))) {
                        continue;
                    }
                    float alpha = OVERLAY_OPACITY * (1.0f - (float) (Math.sqrt(distanceSquared) / maxDistance) * 0.75f);
                    renderTopFace(pose, consumer, (float) (pos.getX() - cameraPos.x),
                            (float) (topY - cameraPos.y), (float) (pos.getZ() - cameraPos.z), alpha);
                }
            }
        }
        bufferSource.endBatch(renderType);
    }

    private static void renderTopFace(PoseStack.Pose pose, VertexConsumer consumer, float minX, float y, float minZ, float alpha) {
        float maxX = minX + 1.0f;
        float maxZ = minZ + 1.0f;

        putTopVertex(pose, consumer, minX, y, minZ, alpha, 0, 0);
        putTopVertex(pose, consumer, minX, y, maxZ, alpha, 0, 1);
        putTopVertex(pose, consumer, maxX, y, maxZ, alpha, 1, 1);
        putTopVertex(pose, consumer, maxX, y, minZ, alpha, 1, 0);
    }

    // This overlay needs explicit overlay UVs and untransformed normals.
    private static void putTopVertex(PoseStack.Pose pose, VertexConsumer consumer,
            float x, float y, float z, float alpha, float u, float v) {
        int light = 15728880;
        int overlay = 655360;
        //? if <1.21 {
        /*Matrix4f matrix = pose.pose();
        consumer.vertex(matrix, x, y, z).color(1.0f, 1.0f, 1.0f, alpha).uv(u, v)
                .overlayCoords(overlay).uv2(light).normal(0, 1, 0).endVertex();
        *///?} else {
        int color = ((int) (alpha * 255) << 24) | 0xFFFFFF;
        consumer.addVertex(pose, x, y, z).setColor(color).setUv(u, v)
                .setOverlay(overlay).setLight(light).setNormal(0, 1, 0);
        //?}
    }
}
