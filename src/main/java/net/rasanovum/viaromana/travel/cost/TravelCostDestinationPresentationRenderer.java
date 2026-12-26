package net.rasanovum.viaromana.travel.cost;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.nbt.NbtCompat;
import net.rasanovum.viaromana.api.client.DestinationPresentationRenderer;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationPresentationPayload;

public final class TravelCostDestinationPresentationRenderer implements DestinationPresentationRenderer {
    @Override
    public ResourceLocation id() {
        return TravelCostDestinationPresentationProvider.ID;
    }

    @Override
    public List<Component> tooltipLines(DestinationPresentationPayload payload) {
        int cost = NbtCompat.getInt(payload.data(), "cost", 0);
        return cost > 0 ? List.of(Component.translatable("gui.viaromana.teleport_cost_levels", cost)) : List.of();
    }
}
