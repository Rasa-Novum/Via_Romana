package net.rasanovum.viaromana.mixins;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.core.LinkHandler;
import net.rasanovum.viaromana.api.graph.DestinationEvents;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.tags.TagGenerator;
import net.rasanovum.viaromana.util.PathUtils;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin {
    @Inject(
            method =
                    "onBlockStateChange(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V",
            at = @At("HEAD"))
    private void viaromana_onBlockStateChange(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
        if (oldState == newState) return;

        ServerLevel world = (ServerLevel) (Object) this;

        if (oldState.is(TagGenerator.WARP_BLOCK_TAG) && !newState.is(TagGenerator.WARP_BLOCK_TAG)) {
            LinkHandler.handleSignDestruction(world, pos);
        }

        if (ViaRomanaConfig.remove_node_on_invalid_path) {
            viaRomana$removeUnsupportedNodes(world, pos, oldState, newState);
        }
    }

    @Unique
    private void viaRomana$removeUnsupportedNodes(
            ServerLevel world, BlockPos pos, BlockState oldState, BlockState newState) {
        if (ViaRomanaConfig.path_quality_threshold <= 0
                || !PathUtils.isBlockValidPath(oldState)
                || PathUtils.isBlockValidPath(newState)) {
            return;
        }

        PathGraph graph = PathNetwork.TYPE.server(world);

        int radius = Math.max(0, ViaRomanaConfig.infrastructure_check_radius);

        for (Node node : graph.nearby(pos.asLong(), Math.nextUp(Math.sqrt(3) * radius))) {
            BlockPos nodePos = node.getBlockPos();
            if (Math.abs(nodePos.getX() - pos.getX()) > radius
                    || Math.abs(nodePos.getY() - pos.getY()) > radius
                    || Math.abs(nodePos.getZ() - pos.getZ()) > radius) {
                continue;
            }
            if (PathUtils.hasInsufficientInfrastructure(world, nodePos, ViaRomanaConfig.path_quality_threshold)) {
                var previous = graph.getDestination(node.getPos());
                if (graph.remove(node.getPos()).changed()) {
                    previous.ifPresent(metadata -> DestinationEvents.changed(
                            new DestinationEvents.Change(world, null, node.getPos(), metadata, null)));
                }
            }
        }
    }
}
