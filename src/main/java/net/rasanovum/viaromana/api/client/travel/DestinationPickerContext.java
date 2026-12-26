package net.rasanovum.viaromana.api.client.travel;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record DestinationPickerContext(
        List<DestinationOption> destinations, BlockPos signPos, BlockPos sourceNodePos, UUID networkId) {}
