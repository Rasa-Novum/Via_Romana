package net.rasanovum.nexus.minecraft;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.entity.player.Player;
//? if >=26.1 {
/*import net.rasanovum.rosetta.client.ClientInputCompat;
*///?}
import net.rasanovum.rosetta.entrypoint.RosettaClientEntrypoint;
import net.rasanovum.rosetta.network.RosettaNetwork;

final class NetworkClient implements RosettaClientEntrypoint {
    private static final int SYNC_RETRY_TICKS = 100;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Nexus-client-graph");
        thread.setDaemon(true);
        return thread;
    });
    private ClientLevel currentLevel;
    private int pendingSyncTicks;

    @Override
    public void onDisconnect() {
        transition(null, true);
    }

    @Override
    public void onClientStopping() {
        onDisconnect();
        worker.shutdownNow();
    }

    @Override
    public void onEndClientTick() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.getConnection() != null ? minecraft.level : null;
        if (currentLevel != level) {
            transition(level, false);
        } else if (level != null) {
            retryPendingSync(level);
        }
        WalkingController.onClientTick();
    }

    @Override
    public void onMovementInput(LocalPlayer player) {
        if (!WalkingController.isWalking()) return;
        float[] move = WalkingController.movementInput(player);
        float forward = move[0];
        float left = move[1];
        boolean recoveryJump = WalkingController.takeRecoveryJump(player);
        //? if >=26.1 {
        /*boolean jump = ClientInputCompat.jumping(player) || recoveryJump;
        ClientInputCompat.set(player, forward, left, jump, false, WalkingController.shouldSprint());
        *///?} else {
        player.input.up = forward > 0.1f;
        player.input.down = forward < -0.1f;
        player.input.forwardImpulse = forward;
        player.input.left = left > 0.1f;
        player.input.right = left < -0.1f;
        player.input.leftImpulse = left;
        player.input.jumping |= recoveryJump;
        //?}
    }

    private void transition(ClientLevel level, boolean disconnected) {
        if (disconnected) updateNetworks(null);
        NetworkEdits.clearClient();
        WalkingController.stopWalking();
        currentLevel = level;
        pendingSyncTicks = 0;
        if (!disconnected) updateNetworks(level);
    }

    private void retryPendingSync(ClientLevel level) {
        boolean anyPending = false;
        for (MinecraftNetwork<?, ?> network : NetworkRuntime.networks()) {
            if (network.synced() && !network.ready()) {
                anyPending = true;
                break;
            }
        }
        if (!anyPending) {
            pendingSyncTicks = 0;
            return;
        }
        if (++pendingSyncTicks < SYNC_RETRY_TICKS) return;
        pendingSyncTicks = 0;
        for (MinecraftNetwork<?, ?> network : NetworkRuntime.networks()) {
            if (network.synced() && !network.ready()) {
                RosettaNetwork.sendToServer(network.beginClientSync(level.dimension(), worker, Minecraft.getInstance()));
            }
        }
    }

    private void updateNetworks(ClientLevel level) {
        for (MinecraftNetwork<?, ?> network : NetworkRuntime.networks()) {
            if (level == null) {
                network.clearClient();
            } else if (network.synced()) {
                RosettaNetwork.sendToServer(network.beginClientSync(level.dimension(), worker, Minecraft.getInstance()));
            }
        }
    }

    @Override
    public void renderWorld(PoseStack poses, ClientLevel level, Player player, float delta, Frustum frustum) {
        WalkingController.onRenderTick(delta);
    }
}
