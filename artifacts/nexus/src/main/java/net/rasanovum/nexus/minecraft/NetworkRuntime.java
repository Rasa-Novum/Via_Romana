package net.rasanovum.nexus.minecraft;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.rasanovum.rosetta.entrypoint.RosettaClientEntrypoint;
import net.rasanovum.rosetta.entrypoint.RosettaCommonEntrypoint;
import net.rasanovum.rosetta.entrypoint.RosettaEntrypoints;
import net.rasanovum.rosetta.event.ServerHooks;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class NetworkRuntime implements RosettaCommonEntrypoint {
    public static final String MOD_ID = "nexus";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final Map<ResourceLocation, MinecraftNetwork<?, ?>> NETWORKS = new ConcurrentHashMap<>();
    private static boolean initialized;

    public static synchronized void initialize() {
        if (initialized) return;
        RosettaNetwork.Channel channel = RosettaNetwork.channel(MOD_ID);
        channel.clientbound(
                "graph", NetworkSyncPacket.class, NetworkSyncPacket::read,
                (packet, player) -> packet.handle(EntityCompat.level(player), player));
        channel.serverbound(
                "request_graph", NetworkSyncRequest.class, NetworkSyncRequest::read,
                (packet, sender) -> packet.handle(EntityCompat.getPlayerServerLevel(sender), sender));
        channel.clientbound(
                "walk", WalkPathPacket.class, WalkPathPacket::read, (packet, player) -> packet.handle(EntityCompat.level(player), player));
        NetworkEdits.registerPackets(channel);
        RosettaEntrypoints.register(new NetworkRuntime());
        initialized = true;
    }

    static void register(MinecraftNetwork<?, ?> network) {
        if (NETWORKS.putIfAbsent(network.id(), network) != null) {
            throw new IllegalArgumentException("Duplicate network " + network.id());
        }
    }

    static MinecraftNetwork<?, ?> network(ResourceLocation id) {
        MinecraftNetwork<?, ?> network = find(id);
        if (network == null) throw new IllegalArgumentException("Unknown network " + id);
        return network;
    }

    static MinecraftNetwork<?, ?> find(ResourceLocation id) { return NETWORKS.get(id); }

    static Collection<MinecraftNetwork<?, ?>> networks() { return NETWORKS.values(); }

    @Override
    public ServerHooks.Callbacks serverHooks() {
        return new ServerHooks.Callbacks() {
            @Override
            public void onPlayerLeave(ServerPlayer player) {
                NETWORKS.values().forEach(network -> network.unsubscribe(player));
            }

            @Override
            public void onPlayerChangedDimension(ServerPlayer player) {
                onPlayerLeave(player);
            }

            @Override
            public void onServerLevelTick(ServerLevel level) {
                if (!level.players().isEmpty()) NETWORKS.values().forEach(network -> network.tickEffects(level));
            }

            @Override
            public void onServerStopping(MinecraftServer server) {
                NETWORKS.values().forEach(MinecraftNetwork::clearServer);
            }
        };
    }

    @Override
    public RosettaClientEntrypoint clientEntrypoint() { return new NetworkClient(); }

    static ResourceKey<Level> readDimension(FriendlyByteBuf buffer) {
        return RegistryCompat.dimensionKey(buffer.readResourceLocation());
    }

    static void writeDimension(FriendlyByteBuf buffer, ResourceKey<Level> dimension) {
        buffer.writeResourceLocation(RegistryCompat.keyLocation(dimension));
    }
}
