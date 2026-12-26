package net.rasanovum.viaromana.api.client.travel;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationPresentationPayload;
import net.rasanovum.viaromana.path.DestinationIcon;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record DestinationOption(
        BlockPos position,
        String name,
        double distance,
        DestinationIcon icon,
        List<DestinationPresentationPayload> presentationPayloads) {}
