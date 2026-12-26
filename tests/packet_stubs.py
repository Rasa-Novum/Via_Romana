"""Shared packet scaffolding for the isolated group and client graph suites."""
PACKET_STUBS = {
    "net/rasanovum/rosetta/network/PacketBuffers.java": """package net.rasanovum.rosetta.network;
        import java.util.function.*;
        import net.minecraft.network.FriendlyByteBuf;
        public class PacketBuffers {
            public static <T> T withBuffer(int limit, Function<FriendlyByteBuf, T> action) {
                return action.apply(new FriendlyByteBuf());
            }
            public static int encodedSize(int limit, Consumer<FriendlyByteBuf> writer) {
                var buffer = new FriendlyByteBuf();
                writer.accept(buffer);
                return buffer.writerIndex();
            }
        }""",
    "net/rasanovum/viaromana/network/packets/GroupSyncS2C.java": """package net.rasanovum.viaromana.network.packets;
        import java.util.List;
        import java.util.UUID;
        import net.minecraft.resources.ResourceKey;
        import net.minecraft.world.level.Level;
        import net.rasanovum.viaromana.api.group.Group;
        public record GroupSyncS2C(ResourceKey<Level> dimension, Mode mode, UUID deletedId, List<Group> groups) {
            public void write(net.minecraft.network.FriendlyByteBuf buffer) {}
            public enum Mode { SNAPSHOT, UPSERT, DELETE }
        }""",
}
