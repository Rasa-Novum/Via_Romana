package net.rasanovum.viaromana.mixins.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.rasanovum.viaromana.client.render.PathSceneManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
    //? if <1.19 {
    /*@Inject(method = "sendBlockUpdated", at = @At("TAIL"))
    private void viaRomana_onBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo callback) {
        PathSceneManager.getInstance().invalidateNearby(pos);
    }
    *///?} else {
    @Inject(
            method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("RETURN"))
    private void viaRomana_onSetBlock(
            BlockPos pos, BlockState state, int flags, int recursionLeft, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValue()) PathSceneManager.getInstance().invalidateNearby(pos);
    }
    //?}
}
