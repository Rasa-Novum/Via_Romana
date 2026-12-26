package net.rasanovum.viaromana.api.client;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationPresentationPayload;

public interface DestinationPresentationRenderer {
    ResourceLocation id();

    List<Component> tooltipLines(DestinationPresentationPayload payload);
}
