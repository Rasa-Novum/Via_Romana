package net.rasanovum.viaromana.addons.builtin.transport.fadeteleport;

import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelContext;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelExecutor;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelLifecycle;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelStartResult;
import net.rasanovum.viaromana.travel.TeleportJourneys;

public final class FadeTeleportExecutor implements TravelExecutor {
    private static final ResourceLocation ID = RegistryCompat.getLocation("via_romana:fade_teleport");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public boolean canExecute(TravelContext context) {
        return !context.route().isEmpty();
    }

    @Override
    public TravelStartResult start(TravelContext context, TravelLifecycle lifecycle) {
        TeleportJourneys.start(context, lifecycle);
        return TravelStartResult.started();
    }
}
