package net.rasanovum.viaromana.addons.builtin.transport.autowalk;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.rasanovum.nexus.minecraft.WalkingMount;
import net.rasanovum.nexus.minecraft.WalkPathPacket;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelContext;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelExecutor;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelLifecycle;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelStartResult;
import net.rasanovum.viaromana.path.PathNetwork;

public final class AutoWalkTransportExecutor implements TravelExecutor {
    public static final ResourceLocation ID = RegistryCompat.getLocation("via_romana:auto_walk_transport");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public boolean canExecute(TravelContext context) {
        return !context.route().isEmpty() && context.route().nodes().size() <= WalkPathPacket.MAX_POSITIONS;
    }

    @Override
    public int priority() {
        return 100;
    }

    @Override
    public boolean physicalTravel() {
        return true;
    }

    @Override
    public TravelStartResult start(TravelContext context, TravelLifecycle lifecycle) {
        if (!WalkingMount.canSteer(context.player())) {
            return TravelStartResult.failed(Component.translatable("message.nexus.cannot_steer"));
        }
        String destination = context.graph().getDestination(context.targetNode().getPos())
                .map(meta -> meta.settings().name())
                .orElse("");
        WalkPathPacket.send(
                context.player(),
                PathNetwork.TYPE.id(),
                context.route().positions(),
                "message.via_romana.navigation_cancelled_drift",
                destination);
        return TravelStartResult.completed();
    }
}
