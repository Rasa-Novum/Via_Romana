package net.rasanovum.viaromana.mixins;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.api.charting.ChartingApi;
import net.rasanovum.viaromana.network.ServerRequestValidator;
import net.rasanovum.viaromana.travel.TeleportJourneys;
import net.rasanovum.viaromana.util.EffectUtils;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

//? if <1.21 {
/*import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import org.spongepowered.asm.mixin.Unique;
*///?}

@Mixin(ServerPlayer.class)
public class ServerPlayerMixin {

    //? if <1.21 {
    /*@Unique
    private boolean viaromana_syncFatigue;
    *///?}

    @Inject(method = "restoreFrom", at = @At("TAIL"))
    private void viaromana_restoreFatigue(ServerPlayer previousPlayer, boolean keepEverything, CallbackInfo ci) {
        if (!keepEverything) {
            ServerRequestValidator.clearVisits(previousPlayer);
            ChartingApi.clearPlayer(previousPlayer);
        }
        ServerPlayer player = (ServerPlayer) (Object) this;
        MobEffectInstance previousFatigue = EffectUtils.getTravellersFatigue(previousPlayer);
        if (previousFatigue != null) {
            player.addEffect(new MobEffectInstance(previousFatigue));
            //? if <1.21 {
            /*viaromana_syncFatigue = true;
            *///?}
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void viaromana_onPlayerTick(CallbackInfo ci) {
        ServerPlayer player = (ServerPlayer) (Object) this;

        if (!player.isAlive() || player.connection == null || !player.connection.isAcceptingMessages()) return;

        //? if <1.21 {
        /*if (viaromana_syncFatigue) {
            viaromana_syncFatigue = false;
            MobEffectInstance fatigue = EffectUtils.getTravellersFatigue(player);
            if (fatigue != null) {
                player.connection.send(new ClientboundUpdateMobEffectPacket(player.getId(), fatigue));
            }
        }
        *///?}

        if (ViaRomanaConfig.enable_teleport_particles && TeleportJourneys.isTeleporting(player)) {
            TeleportJourneys.emitParticles(player);
        }
    }
}
