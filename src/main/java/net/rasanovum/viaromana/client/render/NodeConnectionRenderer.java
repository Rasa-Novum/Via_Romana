package net.rasanovum.viaromana.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.*;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.rasanovum.rosetta.client.render.GeometryBuffers;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.path.NodeType;
import org.joml.Vector3f;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class NodeConnectionRenderer {
    private static final ResourceLocation TEXTURE =
            RegistryCompat.getLocation("via_romana:textures/effect/connection_ribbon.png");

    private static final Vector3f NORMAL_BUFFER = new Vector3f();
    private static final Vector3f[] SPINE_BUFFER = new Vector3f[17];
    private static final Vector3f[] SIDE_PRIMARY_BUFFER = new Vector3f[17];
    private static final Vector3f[] SIDE_CROSSED_BUFFER = new Vector3f[17];

    private static final Vector3f[][] SIDES = {SIDE_PRIMARY_BUFFER, SIDE_CROSSED_BUFFER};

    static {
        for (int i = 0; i < SPINE_BUFFER.length; i++) {
            SPINE_BUFFER[i] = new Vector3f();
            SIDE_PRIMARY_BUFFER[i] = new Vector3f();
            SIDE_CROSSED_BUFFER[i] = new Vector3f();
        }
    }

    private static final float CROSS_ANGLE = (float) Math.toRadians(70.0);
    private static final float CROSS_COS = Mth.cos(CROSS_ANGLE);
    private static final float CROSS_SIN = Mth.sin(CROSS_ANGLE);
    private static final float FADE = 0.1f;
    private static final float HEIGHT_OFFSET = 0.85f;
    private static final float MEANDER_WANDER_SCALE = 0.25f;
    private static final float MEANDER_BOB_SCALE = 0.25f;
    private static final float MEANDER_FREQUENCY = 4f;
    private static final float SLITHER_SPEED = 2f;

    private record Config(float alpha, float width, float speed) {}

    private static final Config DEFAULT_CONFIG = new Config(0.2f, 0.25f, 0.4f);
    private static final Config PREVIEW_CONFIG = new Config(0.35f, 0.25f, 0.35f);

    public static void render(
            PoseStack stack,
            PathSceneManager.RenderContext context,
            GeometryBuffers buffers,
            PathSceneManager manager,
            Frustum frustum) {
        RenderType ribbonType = PathSceneManager.getRenderType(TEXTURE);
        VertexConsumer consumer = buffers.getBuffer(ribbonType);
        PoseStack.Pose lastPose = stack.last();

        for (PathSceneManager.RenderPoint point : manager.getPoints()) {
            if (point.renderPos == null || point.lifeAlpha <= 0) continue;

            if (point.linkPos != null) {
                Vec3 end = Vec3.atCenterOf(point.linkPos);
                draw(lastPose, context, consumer, frustum, point, end, point, DEFAULT_CONFIG);
            }

            for (long neighborPosition : point.connections) {
                if (neighborPosition <= point.pos.asLong()) continue;
                PathSceneManager.RenderPoint neighbor = manager.getPoint(neighborPosition);
                if (neighbor != null && neighbor.renderPos != null && neighbor.lifeAlpha > 0) {
                    Vec3 end = neighbor.renderPos.add(0, HEIGHT_OFFSET, 0);
                    boolean preview = point.type == NodeType.CHARTING_PREVIEW || neighbor.type == NodeType.CHARTING_PREVIEW;
                    draw(lastPose, context, consumer, frustum, point, end, neighbor, preview ? PREVIEW_CONFIG : DEFAULT_CONFIG);
                }
            }
        }
    }

    private static boolean isVisible(Frustum frustum, Vec3 start, Vec3 end) {
        if (frustum == null) return true;
        double minX = Math.min(start.x, end.x) - 1.0;
        double minY = Math.min(start.y, end.y) - 1.0;
        double minZ = Math.min(start.z, end.z) - 1.0;
        double maxX = Math.max(start.x, end.x) + 1.0;
        double maxY = Math.max(start.y, end.y) + 1.0;
        double maxZ = Math.max(start.z, end.z) + 1.0;
        return frustum.isVisible(new AABB(minX, minY, minZ, maxX, maxY, maxZ));
    }

    private static void draw(PoseStack.Pose pose, PathSceneManager.RenderContext context, VertexConsumer consumer,
            Frustum frustum, PathSceneManager.RenderPoint start, Vec3 endPos,
            PathSceneManager.RenderPoint end, Config config) {
        if (!isVisible(frustum, start.renderPos, endPos)) return;
        float endAlpha = end.getFinalAlpha();
        int endColor = end.getColor();
        Vec3 camera = context.cameraPos();
        float startX = (float) (start.renderPos.x - camera.x);
        float startY = (float) (start.renderPos.y - camera.y) + HEIGHT_OFFSET;
        float startZ = (float) (start.renderPos.z - camera.z);
        float endX = (float) (endPos.x - camera.x);
        float endY = (float) (endPos.y - camera.y);
        float endZ = (float) (endPos.z - camera.z);

        float midX = (startX + endX) * 0.5f;
        float midY = (startY + endY) * 0.5f;
        float midZ = (startZ + endZ) * 0.5f;
        float distance = (float) context.playerPos().distanceTo(camera.add(midX, midY, midZ));
        float baseAlpha = PathSceneManager.getDistanceAlpha(distance, config.alpha) * context.globalAlpha();
        if (baseAlpha <= 0.01f) return;

        float dx = endX - startX;
        float dy = endY - startY;
        float dz = endZ - startZ;
        float length = Mth.sqrt(dx * dx + dy * dy + dz * dz);
        if (length <= 1e-6f) return;
        int segmentCount = (int) Mth.clamp(length * 2, 4, 16);
        int vertexCount = segmentCount + 1;

        float time = context.animationTime() * SLITHER_SPEED;
        long seed = start.pos.asLong() ^ BlockPos.containing(endPos).asLong();
        float wanderPhase1 = fastRandom(seed, 1);
        float wanderPhase2 = fastRandom(seed, 2);
        float bobPhase1 = fastRandom(seed, 3);
        float bobPhase2 = fastRandom(seed, 4);

        float directionX = dx / length;
        float directionY = dy / length;
        float directionZ = dz / length;
        horizontalPerpendicular(NORMAL_BUFFER, directionX, directionZ, 1);
        float rightX = NORMAL_BUFFER.x;
        float rightY = NORMAL_BUFFER.y;
        float rightZ = NORMAL_BUFFER.z;

        float upX = directionY * rightZ - directionZ * rightY;
        float upY = directionZ * rightX - directionX * rightZ;
        float upZ = directionX * rightY - directionY * rightX;

        for (int i = 0; i < vertexCount; i++) {
            float t = (float) i / segmentCount;
            float endpointWeight = Mth.sin(t * (float) Math.PI);
            float wanderOffset = (Mth.sin(t * MEANDER_FREQUENCY + wanderPhase1 + time) * 0.6f
                            + Mth.sin(t * MEANDER_FREQUENCY * 2f + wanderPhase2 - time * 0.5f) * 0.3f)
                    * MEANDER_WANDER_SCALE
                    * endpointWeight;
            float bobOffset = (Mth.sin(t * (MEANDER_FREQUENCY - 0.5f) + bobPhase1 - time * 1.2f) * 0.5f
                            + Mth.sin(t * MEANDER_FREQUENCY * 1.75f + bobPhase2 + time) * 0.4f)
                    * MEANDER_BOB_SCALE
                    * endpointWeight;
            SPINE_BUFFER[i].set(
                    startX + dx * t + rightX * wanderOffset + upX * bobOffset,
                    startY + dy * t + rightY * wanderOffset + upY * bobOffset,
                    startZ + dz * t + rightZ * wanderOffset + upZ * bobOffset);
        }

        for (int i = 0; i < vertexCount; i++) {
            Vector3f before = SPINE_BUFFER[Math.max(0, i - 1)];
            Vector3f after = SPINE_BUFFER[Math.min(vertexCount - 1, i + 1)];
            float tangentX = after.x - before.x;
            float tangentY = after.y - before.y;
            float tangentZ = after.z - before.z;

            float tangentLength = Mth.sqrt(tangentX * tangentX + tangentY * tangentY + tangentZ * tangentZ);
            if (tangentLength <= 1e-6f) return;
            tangentX /= tangentLength;
            tangentY /= tangentLength;
            tangentZ /= tangentLength;

            Vector3f side = SIDE_PRIMARY_BUFFER[i];
            horizontalPerpendicular(side, tangentX, tangentZ, config.width());
            rotateCross(SIDE_CROSSED_BUFFER[i], side.x, side.y, side.z, tangentX, tangentY, tangentZ);
        }

        float vScroll = context.animationTime() * config.speed();
        int startColor = start.getColor();
        float startAlpha = start.getFinalAlpha();
        float startR = RenderUtil.channel(startColor, 16);
        float startG = RenderUtil.channel(startColor, 8);
        float startB = RenderUtil.channel(startColor, 0);
        float endR = RenderUtil.channel(endColor, 16);
        float endG = RenderUtil.channel(endColor, 8);
        float endB = RenderUtil.channel(endColor, 0);

        for (int i = 0; i < segmentCount; i++) {
            float t0 = (float) i / segmentCount;
            float t1 = (float) (i + 1) / segmentCount;
            float a0 = baseAlpha * Mth.lerp(t0, startAlpha, endAlpha) * RenderUtil.edgeFade(t0, FADE);
            float a1 = baseAlpha * Mth.lerp(t1, startAlpha, endAlpha) * RenderUtil.edgeFade(t1, FADE);
            float r = Mth.lerp(t1, startR, endR);
            float g = Mth.lerp(t1, startG, endG);
            float b = Mth.lerp(t1, startB, endB);
            float v0 = t0 * length * 0.25f;
            float v1 = t1 * length * 0.25f;

            for (Vector3f[] side : SIDES) {
                addRibbonQuad(pose, consumer, SPINE_BUFFER[i], SPINE_BUFFER[i + 1],
                        side[i], side[i + 1], a0, a1, v0 - vScroll, v1 - vScroll, r, g, b);
            }
        }
    }

    private static void addRibbonQuad(PoseStack.Pose pose, VertexConsumer consumer,
            Vector3f p0, Vector3f p1, Vector3f s0, Vector3f s1,
            float a0, float a1, float v0, float v1, float r, float g, float b) {
        float dx = p1.x - p0.x;
        float dy = p1.y - p0.y;
        float dz = p1.z - p0.z;
        NORMAL_BUFFER.set(dx, dy, dz).cross(s1.x, s1.y, s1.z);
        if (NORMAL_BUFFER.lengthSquared() <= 1e-12f) return;
        NORMAL_BUFFER.normalize();
        float nx = NORMAL_BUFFER.x;
        float ny = NORMAL_BUFFER.y;
        float nz = NORMAL_BUFFER.z;

        RenderUtil.gradientQuad(pose, consumer,
                p0.x - s0.x, p0.y - s0.y, p0.z - s0.z,
                p0.x + s0.x, p0.y + s0.y, p0.z + s0.z,
                p1.x + s1.x, p1.y + s1.y, p1.z + s1.z,
                p1.x - s1.x, p1.y - s1.y, p1.z - s1.z,
                r, g, b, a0, a1, v0, v1, nx, ny, nz, true);
    }

    private static void horizontalPerpendicular(Vector3f dest, float x, float z, float width) {
        float sideX = -z;
        float sideZ = x;
        float length = Mth.sqrt(sideX * sideX + sideZ * sideZ);
        if (length > 1e-6f) {
            dest.set((sideX / length) * width, 0, (sideZ / length) * width);
        } else {
            dest.set(width, 0, 0);
        }
    }

    private static void rotateCross(Vector3f dest, float vx, float vy, float vz, float ax, float ay, float az) {
        float dot = vx * ax + vy * ay + vz * az;
        float cx = vy * az - vz * ay;
        float cy = vz * ax - vx * az;
        float cz = vx * ay - vy * ax;
        dest.set(
                vx * CROSS_COS + cx * CROSS_SIN + ax * dot * (1 - CROSS_COS),
                vy * CROSS_COS + cy * CROSS_SIN + ay * dot * (1 - CROSS_COS),
                vz * CROSS_COS + cz * CROSS_SIN + az * dot * (1 - CROSS_COS));
    }

    private static float fastRandom(long seed, int index) {
        seed = (seed ^ (index * 0x5DEECE66DL)) & ((1L << 48) - 1);
        seed = (seed * 0x5DEECE66DL + 0xBL) & ((1L << 48) - 1);
        return ((int) (seed >>> 24) / (float) (1 << 24)) * 100f;
    }
}
