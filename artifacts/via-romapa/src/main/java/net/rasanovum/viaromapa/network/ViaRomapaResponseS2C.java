package net.rasanovum.viaromapa.network;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromapa.ViaRomapaService;

public record ViaRomapaResponseS2C(
        int requestId, ResourceKey<Level> dimension,
        int minX, int minZ, int maxX, int maxZ, boolean accepted, int remaining) implements RosettaPacket {
    public ViaRomapaResponseS2C {
        if (remaining < -1 || remaining > ViaRomapaService.MAX_EXPLORED_REGIONS) {
            throw new IllegalArgumentException("Invalid remaining exploration quota");
        }
    }

    public ViaRomapaResponseS2C(FriendlyByteBuf buffer) {
        this(buffer.readVarInt(),
                ResourceKey.create(Registries.DIMENSION, RegistryCompat.getLocation(buffer.readUtf(128))),
                buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readInt(),
                buffer.readBoolean(), buffer.readVarInt());
    }

    @Override
    public void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(requestId);
        buffer.writeUtf(RegistryCompat.keyLocation(dimension).toString());
        buffer.writeInt(minX);
        buffer.writeInt(minZ);
        buffer.writeInt(maxX);
        buffer.writeInt(maxZ);
        buffer.writeBoolean(accepted);
        buffer.writeVarInt(remaining);
    }
}
