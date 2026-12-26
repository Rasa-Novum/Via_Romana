package net.rasanovum.viaromapa.network;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.rosetta.util.RegistryCompat;

public record ViaRomapaRequestC2S(
        int requestId,
        ResourceKey<Level> dimension,
        int minRegionX,
        int minRegionZ,
        int maxRegionX,
        int maxRegionZ)
        implements RosettaPacket {
    public ViaRomapaRequestC2S(FriendlyByteBuf buffer) {
        this(
                buffer.readVarInt(),
                ResourceKey.create(Registries.DIMENSION, RegistryCompat.getLocation(buffer.readUtf(128))),
                buffer.readInt(),
                buffer.readInt(),
                buffer.readInt(),
                buffer.readInt());
    }

    @Override
    public void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(requestId);
        buffer.writeUtf(RegistryCompat.keyLocation(dimension).toString());
        buffer.writeInt(minRegionX);
        buffer.writeInt(minRegionZ);
        buffer.writeInt(maxRegionX);
        buffer.writeInt(maxRegionZ);
    }
}
