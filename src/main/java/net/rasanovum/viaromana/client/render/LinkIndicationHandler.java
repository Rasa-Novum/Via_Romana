package net.rasanovum.viaromana.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import java.util.Random;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.client.FadeManager;
import net.rasanovum.viaromana.client.data.ChartingSession;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class LinkIndicationHandler {
    private static int tickCounter = 0;
    private static final int SCAN_INTERVAL = 10;
    private static final double RENDER_RADIUS = 12.0;
    private static final Random RANDOM = new Random();

    private static final ResourceLocation CURSOR = RegistryCompat.getLocation("via_romana:textures/screens/cursor.png");

    private static final int ICON_SIZE = 18;
    private static float currentOpacity = 0.0f;
    private static final float fadeSpeed = 0.25f;

    static final double driftRange = 0.5;

    public static void clear() {
        tickCounter = 0;
        currentOpacity = 0.0f;
    }

    public static void onClientTick() {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null || client.isPaused()) return;

        if (ViaRomanaConfig.enable_custom_cursor) {
            currentOpacity = Mth.clamp(currentOpacity + (isHovering(client) ? fadeSpeed : -fadeSpeed), 0f, 1f);
        } else {
            currentOpacity = 0.0f;
        }

        tickCounter++;
        if (tickCounter % SCAN_INTERVAL != 0 || !ViaRomanaConfig.enable_sign_particles) {
            return;
        }

        spawnNearbyLinkParticles(client);
    }

    public static float getCrosshairAlpha() {
        if (!ViaRomanaConfig.enable_custom_cursor) return 1.0f;
        float globalFade = 1.0f - FadeManager.getCurrentFadeAlpha();
        return (1.0f - currentOpacity) * globalFade;
    }

    public static void render(GuiGraphics graphics, float tickDelta) {
        if (currentOpacity <= 0.05f) return;

        Minecraft mc = Minecraft.getInstance();

        if (ClientCompat.isHudHidden(mc)) return;

        int width = mc.getWindow().getGuiScaledWidth();
        int height = mc.getWindow().getGuiScaledHeight();

        float alpha = currentOpacity;
        float globalFade = 1.0f - FadeManager.getCurrentFadeAlpha();

        alpha *= globalFade;

        if (alpha <= 0.01f) return;

        GuiCompat.blit(
                graphics,
                CURSOR,
                (width - ICON_SIZE) / 2,
                (height - ICON_SIZE) / 2,
                0,
                0,
                ICON_SIZE,
                ICON_SIZE,
                ICON_SIZE,
                ICON_SIZE,
                GuiCompat.argb(1.0f, 1.0f, 1.0f, alpha));
    }

    private static boolean isHovering(Minecraft mc) {
        if (mc.player.isCrouching() || !(mc.hitResult instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK)
            return false;
        BlockPos hitPos = hit.getBlockPos();
        return hitPos.distSqr(mc.player.blockPosition()) <= RENDER_RADIUS * RENDER_RADIUS
                && (PathNetwork.TYPE.client().getNodeBySignPos(hitPos).isPresent()
                        || ClientGraphContext.getInstance().getCharting().isSignLinked(hitPos));
    }

    private static void spawnNearbyLinkParticles(Minecraft client) {
        assert client.player != null;
        BlockPos playerPos = client.player.blockPosition();
        double radiusSq = RENDER_RADIUS * RENDER_RADIUS;

        ClientGraphContext ctx = ClientGraphContext.getInstance();
        PathGraph graph = PathNetwork.TYPE.client();
        ChartingSession charting = ctx.getCharting();

        for (long packed : graph.records().keys(PathNetwork.DESTINATION, PathNetwork.SIGN)) {
            BlockPos signPos = BlockPos.of(packed);
            if (signPos.distSqr(playerPos) <= radiusSq) {
                spawnLinkParticles(client.level, signPos);
            }
        }

        charting.getLinks().forEach(link -> {
            BlockPos signPos = link.signPos();
            if (signPos.distSqr(playerPos) <= radiusSq && graph.getNodeBySignPos(signPos).isEmpty()) {
                spawnLinkParticles(client.level, signPos);
            }
        });
    }

    private static void spawnLinkParticles(Level level, BlockPos pos) {
        double startX = pos.getX() + 0.5 + (RANDOM.nextDouble() - 0.5) * 1.5;
        double startY = pos.getY() + 0.5 + RANDOM.nextDouble() * 0.8;
        double startZ = pos.getZ() + 0.5 + (RANDOM.nextDouble() - 0.5) * 1.5;

        double endX = startX + (RANDOM.nextDouble() - 0.5) * driftRange;
        double endZ = startZ + (RANDOM.nextDouble() - 0.5) * driftRange;

        level.addParticle(ParticleTypes.ENCHANT, endX, startY, endZ, startX - endX, 0, startZ - endZ);
    }
}
