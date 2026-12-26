package net.rasanovum.viaromana.travel.cost;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationContext;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationPresentationPayload;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationPresentationProvider;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelContext;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelExecutor;
import net.rasanovum.viaromana.travel.TravelRegistry;
import net.rasanovum.viaromana.ViaRomanaConfig;

public final class TravelCostDestinationPresentationProvider implements DestinationPresentationProvider {
    public static final ResourceLocation ID = RegistryCompat.getLocation("via_romana:distance_cost");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public List<DestinationPresentationPayload> payloads(DestinationContext context) {
        if (!TravelCost.chargesPlayer(context.player())
                || ViaRomanaConfig.travel_mode == ViaRomanaConfig.TravelMode.IMMERSIVE) return List.of();
        TravelContext probe = context.toTravelContext(context.graph()
                .getDestination(context.sourceNode().getPos())
                .map(metadata -> BlockPos.of(metadata.signPos()))
                .orElse(null));
        TravelExecutor executor = TravelRegistry.selectExecutor(probe).orElse(null);
        if (executor == null) return List.of();
        int cost = TravelCost.quote(probe.withExecutor(executor)).levels();
        if (cost <= 0) return List.of();

        CompoundTag data = new CompoundTag();
        data.putInt("cost", cost);
        return List.of(new DestinationPresentationPayload(ID, data));
    }
}
