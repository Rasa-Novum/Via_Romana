package net.rasanovum.viaromana.core;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelAccessor;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.viaromana.network.packets.DestinationRequestC2S;
import net.rasanovum.viaromana.path.PathNetwork;

public class SignInteract {
    private static BlockPos lastClickedPos = null;
    private static long lastClickTime = 0;
    private static final long CLICK_DEBOUNCE_MS = 100;

    public static boolean clicked(LevelAccessor world, BlockPos blockPos, Entity entity, boolean autoWalkRequested) {
        if (!(entity instanceof Player) || !world.isClientSide()
                || entity.isShiftKeyDown() || !LinkHandler.isSignBlock(world, blockPos)) return false;
        if (!LinkHandler.isSignLinked(world, blockPos) && PathNetwork.TYPE.ready()) return false;

        long currentTime = System.currentTimeMillis();
        if (blockPos.equals(lastClickedPos) && currentTime - lastClickTime < CLICK_DEBOUNCE_MS) return true;
        lastClickedPos = blockPos.immutable();
        lastClickTime = currentTime;
        RosettaNetwork.sendToServer(new DestinationRequestC2S(blockPos, autoWalkRequested));
        return true;
    }
}
