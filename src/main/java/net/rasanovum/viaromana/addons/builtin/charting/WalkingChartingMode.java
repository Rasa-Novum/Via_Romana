package net.rasanovum.viaromana.addons.builtin.charting;

import java.lang.ref.WeakReference;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.api.client.ChartingMode;
import net.rasanovum.viaromana.charting.ChartingSample;
import net.rasanovum.viaromana.client.HudMessageManager;
import net.rasanovum.viaromana.client.data.ChartingSession;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.network.ServerRequestValidator;
import net.rasanovum.viaromana.network.packets.ChartVisitC2S;
import net.rasanovum.viaromana.network.packets.PreProcessChunksC2S;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.util.PathUtils;

public class WalkingChartingMode implements ChartingMode {
    private static final ResourceLocation ID = RegistryCompat.getLocation("via_romana:walking_charting");
    private static final int PREPROCESS_INTERVAL = 5;
    private WeakReference<LocalPlayer> activePlayer;

    @Override
    public ResourceLocation id() { return ID; }

    @Override
    public boolean canStart(ClientLevel level, LocalPlayer player) {
        if (!player.isAlive() || !isValidDimension(player)) return false;
        ClientGraphContext context = ClientGraphContext.getInstance();
        if (!context.readyFor(level.dimension())) {
            HudMessageManager.queueMessage("message.via_romana.charting_sync");
            return false;
        }
        return sufficientInfrastructure(PathUtils.calculateInfrastructureQuality(level, resolveSamplePos(level, player, true)));
    }

    private static boolean sufficientInfrastructure(float quality) {
        if (quality >= ViaRomanaConfig.path_quality_threshold) return true;
        HudMessageManager.queueMessage(PathUtils.insufficientInfrastructureMessage(quality));
        return false;
    }

    @Override
    public void start(ClientLevel level, LocalPlayer player) {
        ChartingSession charting = ClientGraphContext.getInstance().getCharting();
        BlockPos samplePos = resolveSamplePos(level, player, true);
        float infrastructureQuality = PathUtils.calculateInfrastructureQuality(level, samplePos);
        charting.clear();
        activePlayer = new WeakReference<>(player);
        addChartingNode(level, player, charting, samplePos, infrastructureQuality);
    }

    @Override
    public void tick(ClientLevel level, LocalPlayer player) {
        ChartingSession charting = ClientGraphContext.getInstance().getCharting();
        if (!charting.isActive()) {
            activePlayer = null;
            return;
        }
        if (level == null || player == null || !player.isAlive() || !ownsSession(player)) {
            cancel(level, player, false);
            return;
        }

        float nodeDistance = PathUtils.calculateNodeDistance(player);
        if (nodeDistance > ViaRomanaConfig.node_distance_maximum) {
            HudMessageManager.queueMessage("message.via_romana.too_far_from_node_message");
            return;
        }

        BlockPos samplePos = resolveSamplePos(level, player, false);
        float infrastructureQuality = PathUtils.calculateInfrastructureQuality(
                level, samplePos != null ? samplePos : player.blockPosition());
        if (!sufficientInfrastructure(infrastructureQuality)) return;

        if (nodeDistance < ViaRomanaConfig.node_distance_minimum || samplePos == null) {
            HudMessageManager.queueMessage("message.via_romana.path_charting");
            return;
        }

        addChartingNode(level, player, charting, samplePos, infrastructureQuality);
    }

    @Override
    public void finish(ClientLevel level, LocalPlayer player) {
        ChartingSession charting = ClientGraphContext.getInstance().getCharting();
        if (!ownsSession(player)) {
            cancel(level, player, false);
            return;
        }
        if (!charting.hasEnoughNodes()) {
            cancel(level, player, true);
            return;
        }
        if (!charting.isWithinFinishReach(player)) {
            HudMessageManager.queueMessage("message.via_romana.too_far_from_node_message");
            return;
        }

        Component rejection = charting.rejection(null);
        if (rejection != null) {
            HudMessageManager.queueMessage(rejection);
            return;
        }

        charting.submit();
    }

    @Override
    public void cancel(ClientLevel level, LocalPlayer player, boolean showMessage) {
        activePlayer = null;
        if (Minecraft.getInstance().getConnection() != null) {
            RosettaNetwork.sendToServer(new ChartVisitC2S(ChartVisitC2S.Kind.CANCEL, BlockPos.ZERO, BlockPos.ZERO));
        }
        if (showMessage) HudMessageManager.queueMessage("message.via_romana.cancel_charting");
        ClientGraphContext.getInstance().getCharting().clear();
    }

    private boolean ownsSession(LocalPlayer player) {
        return activePlayer != null && activePlayer.get() == player;
    }

    private static boolean isValidDimension(LocalPlayer player) {
        if (PathUtils.isInvalidDimension(player.level())) {
            HudMessageManager.queueMessage("message.via_romana.invalid_dimension");
            return false;
        }
        return true;
    }

    private static BlockPos resolveSamplePos(ClientLevel level, LocalPlayer player, boolean required) {
        BlockPos pos = player.blockPosition();
        if (!isPlayerOnGround(player) && !player.isInWater() && !player.isPassenger()) {
            BlockPos grounded = snapDownToSolidSurface(level, pos);
            if (grounded != null) pos = grounded;
            else if (!required && !player.getAbilities().flying) return null;
        }
        if (collisionMaxY(level, pos) > 1.0) {
            BlockPos nudged = nearestWalkableNeighbor(level, pos, player.getX(), player.getZ());
            return nudged != null || !required ? nudged : pos;
        }
        return pos;
    }

    private static boolean isPlayerOnGround(LocalPlayer player) {
        //? if <1.20.1 {
        /*return player.isOnGround();
        *///?} else {
        return player.onGround();
        //?}
    }

    private static double collisionMaxY(ClientLevel level, BlockPos pos) {
        VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos, CollisionContext.empty());
        return shape.isEmpty() ? -1.0 : shape.max(Direction.Axis.Y);
    }

    private static BlockPos snapDownToSolidSurface(ClientLevel level, BlockPos origin) {
        for (int dy = 0; dy <= 3; dy++) {
            BlockPos probe = origin.below(dy);
            double maxY = collisionMaxY(level, probe);
            if (maxY > 1.0) return null;
            if (maxY >= 0.0) return maxY <= 0.5 ? probe : probe.above();
            if (!level.getFluidState(probe).isEmpty()) return null;
        }
        return null;
    }

    private static BlockPos nearestWalkableNeighbor(ClientLevel level, BlockPos origin, double playerX, double playerZ) {
        BlockPos best = null;
        double bestDistSq = Double.POSITIVE_INFINITY;
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos grounded = snapDownToSolidSurface(level, origin.relative(dir));
            if (grounded == null || Math.abs(grounded.getY() - origin.getY()) > 1
                    || collisionMaxY(level, grounded) > 0.5) continue;
            double dx = (grounded.getX() + 0.5) - playerX;
            double dz = (grounded.getZ() + 0.5) - playerZ;
            double distSq = dx * dx + dz * dz;
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = grounded;
            }
        }
        return best;
    }

    private static boolean canSnap(LocalPlayer player, BlockPos origin, BlockPos candidate) {
        return Math.abs(candidate.getY() - origin.getY()) <= 1 && ServerRequestValidator.canInteract(player, candidate);
    }

    private static ChartingSample sampleAt(LocalPlayer player, ChartingSession charting, BlockPos pos, float quality) {
        // A configured snap radius can exceed the server's interaction reach.
        PathGraph graph = PathNetwork.TYPE.client();
        Node persistent = graph.nearest(pos.asLong(), ViaRomanaConfig.node_utility_distance,
                node -> canSnap(player, pos, node.getBlockPos())).orElse(null);
        NodeData temporary = charting.getNearestCommitNode(pos, ViaRomanaConfig.node_utility_distance)
                .filter(node -> canSnap(player, pos, node.pos()))
                .orElse(null);
        if (temporary != null && (persistent == null
                || temporary.pos().distSqr(pos) < persistent.getBlockPos().distSqr(pos))) {
            return new ChartingSample(temporary.pos(), temporary.quality());
        }
        return persistent == null
                ? new ChartingSample(pos, quality)
                : new ChartingSample(persistent.getBlockPos(), persistent.getQuality());
    }

    private static void addChartingNode(ClientLevel level, LocalPlayer player, ChartingSession charting,
                                        BlockPos pos, float quality) {
        ChartingSample sample = sampleAt(player, charting, pos, quality);
        if (sample.pos().equals(charting.lastNodePos())) return;
        Component rejection = charting.rejection(sample);
        if (rejection != null) {
            HudMessageManager.queueMessage(rejection);
            return;
        }
        var kind = charting.isActive() ? ChartVisitC2S.Kind.SAMPLE : ChartVisitC2S.Kind.START;
        charting.addSample(sample);
        RosettaNetwork.sendToServer(new ChartVisitC2S(kind, sample.pos(), BlockPos.ZERO));
        if (Math.random() > 0.9) playCartographySound(level, player);

        List<NodeData> tempNodes = charting.getPreviewNodes();
        if (tempNodes.size() == 2 || tempNodes.size() % PREPROCESS_INTERVAL == 0) {
            RosettaNetwork.sendToServer(new PreProcessChunksC2S(tempNodes));
        }
    }

    private static void playCartographySound(ClientLevel level, LocalPlayer player) {
        var sound = RegistryCompat.registryGet(
                BuiltInRegistries.SOUND_EVENT,
                RegistryCompat.getLocation("minecraft:ui.cartography_table.take_result"));
        assert sound != null;

        level.playLocalSound(player.getX(), player.getY(), player.getZ(), sound, SoundSource.PLAYERS, 1, 1, false);
    }
}
