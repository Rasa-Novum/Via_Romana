package net.rasanovum.cartography.network.packets;

import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.map.TerrainStreamService;
import net.rasanovum.cartography.map.terrain.TerrainSection;
import net.rasanovum.rosetta.network.PacketCollections;
import net.rasanovum.rosetta.network.RosettaPacket;

public record MapSectionRequestC2S(long epoch, long batch, List<Entry> entries) implements RosettaPacket {
    public static final int MAX_ENTRIES = 128;

    public record Entry(int x, int z, int section, long revision) {
        public Entry {
            if (Math.abs((long) x) > 60000 || Math.abs((long) z) > 60000
                    || !TerrainSection.valid(section) || revision <= 0) {
                throw new IllegalArgumentException("Invalid terrain section request");
            }
        }

        public Entry(FriendlyByteBuf buffer) {
            this(buffer.readInt(), buffer.readInt(), buffer.readVarInt(), buffer.readLong());
        }

        public void write(FriendlyByteBuf buffer) {
            buffer.writeInt(x);
            buffer.writeInt(z);
            buffer.writeVarInt(section);
            buffer.writeLong(revision);
        }
    }

    public MapSectionRequestC2S {
        if (epoch <= 0 || batch <= 0 || entries.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("Invalid terrain section batch");
        }
        entries = List.copyOf(entries);
    }

    public MapSectionRequestC2S(FriendlyByteBuf buffer) {
        this(buffer.readLong(), buffer.readLong(), PacketCollections.read(buffer, MAX_ENTRIES, Entry::new));
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeLong(epoch);
        buffer.writeLong(batch);
        PacketCollections.write(buffer, entries, (out, entry) -> entry.write(out));
    }

    public void handle(Level level, Player player) {
        if (level instanceof ServerLevel server && player instanceof ServerPlayer sender) {
            TerrainStreamService.requestSections(server, sender, this);
        }
    }
}
