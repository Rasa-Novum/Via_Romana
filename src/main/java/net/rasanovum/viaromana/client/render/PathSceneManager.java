package net.rasanovum.viaromana.client.render;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.client.ClientAddonRegistry;
import net.rasanovum.viaromana.client.data.ChartingSession;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class PathSceneManager {
    private static final PathSceneManager INSTANCE = new PathSceneManager();

    public static PathSceneManager getInstance() { return INSTANCE; }

    public static final float RENDER_DISTANCE = 32.0f;
    public static final float FADE_BUFFER = 4.0f;
    static final float NODE_HEIGHT = 2.0f;
    private static final float NODE_RENDER_Y_OFFSET = 0.25f;
    private static final float NEAR_FADE_START = 1.0f;
    private static final float NEAR_FADE_END = 0.5f;

    private static final float APPEAR_DELAY_SEC = 1.0f;
    private static final float FADE_OUT_SPEED = 6.0f;
    private static final float PULSE_SPEED = 2.0f;

    private static final float ALPHA_MIN = 0.6f;
    private static final float ALPHA_MAX = 0.9f;

    private final Long2ObjectMap<RenderPoint> points = new Long2ObjectOpenHashMap<>();

    private long nextShaderPoll;
    private ClientLevel sceneLevel;
    private float globalAlpha = 0.0f;
    private float vignetteIntensity = 0.0f;
    private int vignetteColor = 0xFFFFFF;

    private boolean lastShaderActiveState = false;
    private String lastPackName = "NONE";

    public record RenderContext(Vec3 cameraPos, Vec3 playerPos, float animationTime, float globalAlpha) {}

    public Collection<RenderPoint> getPoints() { return points.values(); }

    public RenderPoint getPoint(long packedPos) { return points.get(packedPos); }

    public static float getVignetteIntensity() { return INSTANCE.vignetteIntensity * INSTANCE.globalAlpha; }

    public static int getVignetteColor() { return INSTANCE.vignetteColor; }

    public void setGlobalAlpha(float alpha) { this.globalAlpha = alpha; }

    boolean isSceneFor(ClientLevel level) {
        return sceneLevel == level;
    }

    public void tick(ClientLevel level, Player player) {
        if (sceneLevel != level) {
            clear();
            sceneLevel = level;
        }
        long now = System.nanoTime();
        if (nextShaderPoll == 0L || now - nextShaderPoll >= 0L) {
            nextShaderPoll = now + 500_000_000L;
            boolean shaderActive = RenderUtil.ShaderHelper.areShadersActive();
            String packName = shaderActive ? RenderUtil.ShaderHelper.getShaderPackName() : null;
            if (shaderActive != lastShaderActiveState || !Objects.equals(packName, lastPackName)) {
                RenderUtil.ShaderHelper.configureForActiveShader(packName);
                lastShaderActiveState = shaderActive;
                lastPackName = packName;
            }
        }

        points.values().forEach(point -> point.isRemoving = true);
        ClientGraphContext ctx = ClientGraphContext.getInstance();
        PathGraph pathGraph = PathNetwork.TYPE.client();
        ChartingSession charting = ctx.getCharting();

        float queryRadius = RENDER_DISTANCE + FADE_BUFFER;

        for (Node node : pathGraph.nearby(player.blockPosition().asLong(), queryRadius)) {
            long packed = node.getPos();
            RenderPoint p = upsert(packed, node.getType());
            p.isUneditable = !pathGraph.canEditNode(player, packed);
            p.linkPos = pathGraph.getDestination(packed).map(meta -> BlockPos.of(meta.signPos())).orElse(null);

            for (long neighbor : node.getConnectedNodes()) {
                p.connections.add(neighbor);
            }
        }

        BlockPos lastTempPos = null;
        for (Node.NodeData node : charting.getPreviewNodes()) {
            BlockPos pos = node.pos();
            long packed = pos.asLong();
            RenderPoint p = upsert(packed, node.type());
            p.isUneditable = false;
            p.linkPos = charting.getLinkForNode(pos).map(link -> link.signPos()).orElse(null);

            if (lastTempPos != null) {
                p.connections.add(lastTempPos.asLong());
                RenderPoint prev = points.get(lastTempPos.asLong());
                if (prev != null) prev.connections.add(packed);
            }
            lastTempPos = pos;
        }

        for (RenderPoint p : points.values()) {
            if (p.isRemoving) continue;
            boolean chunkLoaded = level.getChunkSource().hasChunk(p.pos.getX() >> 4, p.pos.getZ() >> 4);
            if (p.renderPos == null || (!p.isYFinalized && chunkLoaded)) {
                double y = chunkLoaded
                        ? RenderUtil.findSuitableYPosition(level, p.pos, NODE_RENDER_Y_OFFSET, 5, 5)
                        : p.pos.getY() + NODE_RENDER_Y_OFFSET;
                p.renderPos = new Vec3(p.pos.getX() + 0.5, y, p.pos.getZ() + 0.5);
                if (chunkLoaded) p.isYFinalized = true;
            }
        }
    }

    private RenderPoint upsert(long packed, NodeType type) {
        RenderPoint point = points.computeIfAbsent(packed, key -> new RenderPoint(BlockPos.of(key), type));
        point.type = type;
        point.isRemoving = false;
        point.connections.clear();
        return point;
    }

    public void animate(Vec3 playerPos, float animationTime, float dt) {
        double minDst = ViaRomanaConfig.node_utility_distance;
        RenderPoint selected = null;
        for (RenderPoint p : points.values()) {
            p.distance = p.getDistanceTo(playerPos);
            if (!p.isRemoving && !p.isUneditable && p.distance < minDst) {
                minDst = p.distance;
                selected = p;
            }
        }

        RenderPoint vignettePoint = null;
        var it = points.values().iterator();
        while (it.hasNext()) {
            RenderPoint p = it.next();
            p.age += dt;
            double d = p.distance;
            updatePointAlpha(p, p == selected, animationTime, dt);
            if (p.lifeAlpha > 0.05f && !p.isRemoving && !p.isUneditable
                    && (vignettePoint == null || Double.compare(d, vignettePoint.distance) < 0)) {
                vignettePoint = p;
            }

            if (p.isRemoving && p.lifeAlpha <= 0.01f) it.remove();
        }
        vignetteIntensity = vignettePoint == null ? 0f : calculateVignette(vignettePoint.distance) * vignettePoint.lifeAlpha;
        vignetteColor = vignettePoint == null ? 0xFFFFFF : vignettePoint.getColor();
    }

    private void updatePointAlpha(RenderPoint p, boolean selected, float animationTime, float dt) {
        if (p.isRemoving) {
            p.lifeAlpha = Math.max(0f, p.lifeAlpha - FADE_OUT_SPEED * dt);
        } else {
            p.lifeAlpha = p.type == NodeType.CHARTING_PREVIEW ? Mth.clamp(p.age / APPEAR_DELAY_SEC, 0.0f, 1.0f) : 1.0f;
        }

        p.distAlpha = getDistanceAlpha(p.distance, 1.0f);

        float amplitude = (ALPHA_MAX - ALPHA_MIN) / 2f;
        float offset = ALPHA_MIN + amplitude;
        float targetPulse = selected ? (float) (Math.sin(animationTime * Math.PI * PULSE_SPEED) * amplitude + offset) : 1.0f;

        p.pulseAlpha = Mth.lerp(RenderUtil.smoothingFactor(6.32f, dt), p.pulseAlpha, targetPulse);
    }

    public void invalidateNearby(BlockPos pos) {
        for (RenderPoint point : points.values()) {
            if (point.pos.getX() == pos.getX()
                    && point.pos.getZ() == pos.getZ()
                    && Math.abs(point.pos.getY() - pos.getY()) <= 6) {
                point.isYFinalized = false;
            }
        }
    }

    public void clear() {
        points.clear();
        vignetteIntensity = 0f;
        vignetteColor = 0xFFFFFF;
        globalAlpha = 0f;
        sceneLevel = null;
        nextShaderPoll = 0L;
    }

    public static RenderType getRenderType(ResourceLocation texture) {
        return RenderUtil.ShaderHelper.getShaderSpecificType(texture);
    }

    public static float getDistanceAlpha(double distance, float baseAlpha) {
        if (distance < NEAR_FADE_END) return 0.0f;
        float alpha = baseAlpha;
        if (distance < NEAR_FADE_START)
            alpha *= (float) ((distance - NEAR_FADE_END) / (NEAR_FADE_START - NEAR_FADE_END));
        else
            if (distance > RENDER_DISTANCE)
                alpha *= (1.0f - Mth.clamp((float) (distance - RENDER_DISTANCE) / FADE_BUFFER, 0.0f, 1.0f));
        return alpha;
    }

    public static float calculateVignette(double d) {
        if (d >= NEAR_FADE_START) return 0f;
        return 0.3f * (1f - (float) Mth.clamp((d - NEAR_FADE_END) / (NEAR_FADE_START - NEAR_FADE_END), 0, 1));
    }

    public static class RenderPoint {
        public final BlockPos pos;
        public NodeType type;
        public BlockPos linkPos;
        public Vec3 renderPos;
        public boolean isYFinalized = false;
        public final LongSet connections = new LongOpenHashSet();
        public float lifeAlpha = 0f, distAlpha = 0f, pulseAlpha = 1f, age = 0f;
        public boolean isRemoving = false, isUneditable = false;
        public double distance = 0;
        long lastSoundTime;

        public RenderPoint(BlockPos pos, NodeType type) {
            this.pos = pos;
            this.type = type;
        }

        public int getColor() { return ClientAddonRegistry.nodeColor(type); }

        public float getFinalAlpha() {
            float base = lifeAlpha * distAlpha * pulseAlpha;
            return Mth.clamp(
                    base + RenderUtil.ShaderHelper.shaderAlphaOffset, 0f, 1f);
        }

        public double getDistanceTo(Vec3 eyePos) {
            if (renderPos == null) return 1e6;
            double bottom = renderPos.y - NODE_RENDER_Y_OFFSET;
            double top = bottom + NODE_HEIGHT;
            double dx = eyePos.x - renderPos.x;
            double dy = eyePos.y - Mth.clamp(eyePos.y, bottom, top);
            double dz = eyePos.z - renderPos.z;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            return eyePos.y < bottom || eyePos.y >= top ? Math.max(distance, NEAR_FADE_START) : distance;
        }
    }
}
