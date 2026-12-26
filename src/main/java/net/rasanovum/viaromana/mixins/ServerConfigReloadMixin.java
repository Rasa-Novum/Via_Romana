package net.rasanovum.viaromana.mixins;

import eu.midnightdust.lib.config.MidnightConfig;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.MinecraftServer;
import net.rasanovum.viaromana.ViaRomana;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftServer.class)
public abstract class ServerConfigReloadMixin {
    @Inject(method = "reloadResources", at = @At("HEAD"))
    private void viaRomana$reloadConfig(Collection<String> packs, CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        MidnightConfig.configInstances.get(ViaRomana.MODID).loadValuesFromJson();
    }
}
