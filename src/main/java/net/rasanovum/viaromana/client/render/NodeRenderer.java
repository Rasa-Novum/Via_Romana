package net.rasanovum.viaromana.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.rasanovum.rosetta.client.render.GeometryBuffers;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomanaClientEntrypoint;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.items.ChartingMap;
import net.rasanovum.viaromana.client.gui.MapDestinationOverlay;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class NodeRenderer {
    private static final float BEAM_H = PathSceneManager.NODE_HEIGHT, BEAM_W = 0.6f, FADE = 0.5f;
    private static final int SEGMENTS = 8;

    private static final ResourceLocation TEXTURE =
            RegistryCompat.getLocation("via_romana:textures/effect/node_beam.png");

    public static final int CHARTING_COLOR = 0x00FF00;
    private static float globalAlpha = 0f, animTime = 0f;
    private static long lastTime = 0L;

    private static boolean active;

    public static void clear() {
        MapDestinationOverlay.clearBuffers();
        active = false;
        globalAlpha = 0f;
        animTime = 0f;
        lastTime = 0L;
    }

    public static void onClientTick() {
        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (minecraft.level == null || player == null || minecraft.isPaused()) return;
        active = isChartingVisible(player);
        PathSceneManager manager = PathSceneManager.getInstance();
        if (active) manager.tick(minecraft.level, player);
    }

    static boolean isChartingVisible(Player player) {
        return ClientGraphContext.getInstance().getCharting().isActive()
                || isHoldingChartingMap(player);
    }

    static boolean isHoldingChartingMap(Player player) {
        return player != null && (player.getMainHandItem().getItem() instanceof ChartingMap
                || player.getOffhandItem().getItem() instanceof ChartingMap);
    }

    public static void renderNodeBeams(
            PoseStack poseStack, ClientLevel level, Player player, float partialTicks, Frustum frustum) {
        long now = System.nanoTime();
        float dt = lastTime == 0L ? 1f / 60f : Mth.clamp((now - lastTime) / 1e9f, 0f, 0.1f);
        lastTime = now;
        if (Minecraft.getInstance().isPaused()) dt = 0f;
        animTime += dt;

        globalAlpha = Mth.lerp(RenderUtil.smoothingFactor(3.08f, dt), globalAlpha, active ? 1.0f : 0.0f);
        PathSceneManager manager = PathSceneManager.getInstance();
        manager.setGlobalAlpha(globalAlpha);

        if (!active && globalAlpha <= 0.001f) {
            if (!manager.getPoints().isEmpty()) manager.clear();
            return;
        }

        if (!manager.isSceneFor(level)) return;

        Vec3 playerPos = player.getEyePosition(partialTicks);
        manager.animate(playerPos, animTime, dt);

        Vec3 cameraPos = ClientCompat.cameraPosition(ClientCompat.mainCamera(Minecraft.getInstance()));
        PathSceneManager.RenderContext ctx =
                new PathSceneManager.RenderContext(cameraPos, playerPos, animTime, globalAlpha);

        GeometryBuffers bufferSource = ViaRomanaClientEntrypoint.worldBuffers();

        RenderType beamType = PathSceneManager.getRenderType(TEXTURE);
        VertexConsumer beamCons = bufferSource.getBuffer(beamType);

        PoseStack.Pose lastPose = poseStack.last();
        for (PathSceneManager.RenderPoint p : manager.getPoints()) {
            if (p.renderPos == null || p.isUneditable) continue;

            AABB beamBounds = new AABB(
                    p.renderPos.x - BEAM_W,
                    p.renderPos.y,
                    p.renderPos.z - BEAM_W,
                    p.renderPos.x + BEAM_W,
                    p.renderPos.y + BEAM_H,
                    p.renderPos.z + BEAM_W);
            if (frustum != null && !frustum.isVisible(beamBounds)) continue;

            drawBeam(lastPose, beamCons, p, ctx);
            if (p.lastSoundTime <= level.getGameTime() - 40) {
                p.lastSoundTime = level.getGameTime();
                level.playLocalSound(
                        p.renderPos.x,
                        p.renderPos.y + 1,
                        p.renderPos.z,
                        SoundEvents.BEACON_AMBIENT,
                        SoundSource.AMBIENT,
                        0.3f * ctx.globalAlpha(),
                        1.0f,
                        false);
            }
        }
        bufferSource.endBatch(beamType);

        NodeConnectionRenderer.render(poseStack, ctx, bufferSource, manager, frustum);

        bufferSource.endBatch();
    }

    private static void drawBeam(
            PoseStack.Pose pose,
            VertexConsumer consumer,
            PathSceneManager.RenderPoint p,
            PathSceneManager.RenderContext ctx) {
        float alpha = p.getFinalAlpha() * ctx.globalAlpha();

        if (alpha <= 0.001f || p.renderPos == null) return;

        double rx = p.renderPos.x - ctx.cameraPos().x;
        double ry = p.renderPos.y - ctx.cameraPos().y;
        double rz = p.renderPos.z - ctx.cameraPos().z;

        int color = p.getColor();
        float r = RenderUtil.channel(color, 16);
        float g = RenderUtil.channel(color, 8);
        float b = RenderUtil.channel(color, 0);

        long seed = p.pos.asLong();
        float nodeOffset = ((int) ((seed ^ (seed >>> 32)) & 0xFFFF) / 65535f) * 10f;
        float vOff = -(ctx.animationTime() + nodeOffset);
        float hw = BEAM_W / 2f;

        for (int i = 0; i < SEGMENTS; i++) {
            float t0 = (float) i / SEGMENTS;
            float t1 = (float) (i + 1) / SEGMENTS;
            float y0 = t0 * BEAM_H;
            float y1 = t1 * BEAM_H;

            float a0 = alpha * RenderUtil.edgeFade(t0, FADE);
            float a1 = alpha * RenderUtil.edgeFade(t1, FADE);

            float v0 = vOff + (t0 * BEAM_H * 0.5f);
            float v1 = vOff + (t1 * BEAM_H * 0.5f);

            drawFace(pose, consumer, (float) (rx - hw), (float) (ry + y0), (float) rz,
                    (float) (rx + hw), (float) (ry + y1), (float) rz, a0, a1, r, g, b, v0, v1, 0, 1);
            drawFace(pose, consumer, (float) rx, (float) (ry + y0), (float) (rz - hw),
                    (float) rx, (float) (ry + y1), (float) (rz + hw), a0, a1, r, g, b, v0, v1, 1, 0);
        }
    }

    private static void drawFace(PoseStack.Pose pose, VertexConsumer cons,
            float x0, float y0, float z0, float x1, float y1, float z1,
            float a0, float a1, float r, float g, float b, float v0, float v1, float nx, float nz) {
        RenderUtil.gradientQuad(pose, cons, x0, y0, z0, x1, y0, z1,
                x1, y1, z1, x0, y1, z0, r, g, b, a0, a1, v0, v1, nx, 0, nz, false);
    }
}
