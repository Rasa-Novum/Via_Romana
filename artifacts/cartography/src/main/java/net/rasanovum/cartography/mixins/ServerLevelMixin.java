package net.rasanovum.cartography.mixins;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.map.ChunkPixelRenderer;
import net.rasanovum.cartography.map.ServerMaps;
import net.rasanovum.cartography.map.storage.*;
import net.rasanovum.rosetta.util.WorldCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin implements ServerMapManagerHolder {
    @Unique
    private volatile ServerMapManager cartography$mapManager;

    @Override
    public ServerMapManager cartography$getMapManager() {
        ServerMapManager manager = cartography$mapManager;
        if (manager == null) {
            synchronized (this) {
                manager = cartography$mapManager;
                if (manager == null) {
                    manager = ServerMaps.createManagerForLevel((ServerLevel) (Object) this);
                    cartography$mapManager = manager;
                }
            }
        }
        return manager;
    }

    @Override
    public ServerMapManager cartography$peekMapManager() {
        return cartography$mapManager;
    }

    @Override
    public synchronized void cartography$clearMapManager() {
        cartography$mapManager = null;
    }

    @Inject(
            method =
                    "onBlockStateChange(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V",
            at = @At("HEAD"))
    private void cartography$blockChanged(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
        if (oldState == newState) return;
        ServerLevel world = (ServerLevel) (Object) this;
        if (Cartography.settings().refreshSeconds() == 0) return;

        ServerMapManager manager = cartography$mapManager;
        if (manager == null) {
            return;
        }
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        int oldEmission = oldState.getLightEmission();
        int newEmission = newState.getLightEmission();
        boolean lightChanged = oldEmission != newEmission;
        if (!lightChanged && !manager.hasWorldChunk(chunkX, chunkZ)) {
            return;
        }

        LevelChunk levelChunk = world.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (levelChunk == null) return;

        var dimension = world.dimensionType();
        if (dimension.hasCeiling()) {
            if (pos.getY() >= WorldCompat.minBuildHeight(world) + dimension.logicalHeight()) return;
        } else {
            Heightmap.Types type =
                    Cartography.settings().allBlocks() ? Heightmap.Types.WORLD_SURFACE : Heightmap.Types.MOTION_BLOCKING;
            int surfaceY = levelChunk.getHeight(type, pos.getX() & 15, pos.getZ() & 15);
            if (pos.getY() < surfaceY - ChunkPixelRenderer.SURFACE_SCAN_DEPTH) return;
        }

        if (lightChanged) {
            int radius = Math.max(0, Math.max(oldEmission, newEmission) - 1);
            int minChunkX = (pos.getX() - radius) >> 4;
            int maxChunkX = (pos.getX() + radius) >> 4;
            int minChunkZ = (pos.getZ() - radius) >> 4;
            int maxChunkZ = (pos.getZ() + radius) >> 4;
            for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                    if (manager.hasWorldChunk(cx, cz)) {
                        ServerMaps.markChunkDirty(world, manager, new ChunkPos(cx, cz));
                    }
                }
            }
            return;
        }

        // Equal map colours can hide changes in fluid depth, transparency or light.
        ServerMaps.markChunkDirty(world, manager, new ChunkPos(chunkX, chunkZ));
    }
}
