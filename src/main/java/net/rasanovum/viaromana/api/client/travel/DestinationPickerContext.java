package net.rasanovum.viaromana.api.client.travel;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationOption;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record DestinationPickerContext(
        List<DestinationOption> destinations, BlockPos signPos, BlockPos sourceNodePos, UUID networkId, SignTiming signTiming) {
    public record SignTiming(long interactionAt, long signChecks, long sceneRequest, long pathfinding, long discovery) {}

    public DestinationPickerContext(List<DestinationOption> destinations, BlockPos signPos, BlockPos sourceNodePos, UUID networkId) {
        this(destinations, signPos, sourceNodePos, networkId, null);
    }

    public DestinationPickerContext {
        destinations = List.copyOf(destinations);
    }
}
