package net.rasanovum.cartography;

import net.rasanovum.rosetta.util.EntityCompat;
import java.util.Objects;
import jdk.jfr.FlightRecorder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.cartography.map.*;
import net.rasanovum.cartography.network.packets.*;
import net.rasanovum.cartography.util.PerformanceEvent;
import net.rasanovum.rosetta.entrypoint.*;
import net.rasanovum.rosetta.event.ServerHooks;
import net.rasanovum.rosetta.network.RosettaNetwork;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Cartography implements RosettaCommonEntrypoint {
    public static final String MOD_ID = "cartography";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static volatile MapSettings settings = MapSettings.DEFAULT;
    private static MinecraftServer server;
    private static boolean initialized;

    public static MapSettings settings() {
        return settings;
    }

    public static MinecraftServer server() {
        return server;
    }

    public static void configure(MapSettings value) {
        if (server != null) {
            throw new IllegalStateException("Use reload while the server is running");
        }
        settings = Objects.requireNonNull(value);
    }

    public static void initialize() {
        if (initialized) {
            return;
        }
        initialized = true;
        FlightRecorder.register(PerformanceEvent.class);
        RosettaNetwork.Channel channel = RosettaNetwork.channel(MOD_ID);
        channel.clientbound(
                "map_manifest_v11_s2c",
                MapManifestS2C.class,
                MapManifestS2C::new, (packet, player) -> packet.handle(EntityCompat.level(player), player));
        channel.serverbound("map_section_request_v2", MapSectionRequestC2S.class, MapSectionRequestC2S::new,
                (packet, sender) -> packet.handle(EntityCompat.getPlayerServerLevel(sender), sender));
        channel.clientbound("map_section_v2", MapSectionS2C.class, MapSectionS2C::new,
                (packet, player) -> packet.handle(EntityCompat.level(player)));
        RosettaEntrypoints.register(new Cartography());
    }

    /** Starting the same server twice is safe regardless of hook order. */
    public static void start(MinecraftServer value) {
        if (server == value) {
            return;
        }
        if (server != null) {
            throw new IllegalStateException("Map service already owns a server");
        }
        server = Objects.requireNonNull(value);
        MapColorManager.refresh();
        ServerMaps.init();
        BiomeProfiler.loadPalette(value);
    }

    public static void reload(MinecraftServer value, MapSettings replacement) {
        if (server != value) {
            throw new IllegalStateException("Wrong map server");
        }
        Objects.requireNonNull(replacement);
        if (settings.equals(replacement)) return;
        if (!settings.storageNamespace().equals(replacement.storageNamespace())) {
            throw new IllegalArgumentException("Storage namespace cannot change during a session");
        }
        boolean reprofile = settings.allBlocks() != replacement.allBlocks();
        TerrainStreamService.clear();
        ServerMaps.shutdown();
        settings = replacement;
        MapColorManager.refresh();
        ServerMaps.init();
        if (reprofile) {
            BiomeProfiler.reprofileAllBiomes(value);
        }
        for (ServerPlayer player : value.getPlayerList().getPlayers()) {
            TerrainStreamService.syncPlayer(player);
        }
    }

    @Override
    public ServerHooks.Callbacks serverHooks() {
        return new ServerHooks.Callbacks() {
            @Override
            public void onServerStarting(MinecraftServer value) {
                start(value);
            }

            @Override
            public void onServerStarted(MinecraftServer value) {
                BiomeProfiler.profileAllBiomes(value);
            }

            @Override
            public void onServerLevelTick(ServerLevel level) {
                if (level == server.overworld()) {
                    BiomeProfiler.profileNewBiome(server);
                }
                ServerMaps.tick(level);
                TerrainStreamService.tick(level);
            }

            @Override
            public void onPlayerJoin(ServerPlayer player) {
                TerrainStreamService.syncPlayer(player);
            }

            @Override
            public void onPlayerLeave(ServerPlayer player) {
                TerrainStreamService.clearPlayer(player);
            }

            @Override
            public void onPlayerChangedDimension(ServerPlayer player) {
                TerrainStreamService.syncPlayer(player);
            }

            @Override
            public void onServerStopping(MinecraftServer value) {
                shutdownStep("terrain streaming", TerrainStreamService::clear);
                shutdownStep("server maps", ServerMaps::shutdown);
                server = null;
                shutdownStep("Anvil cache", AnvilChunkReader::clearCache);
                shutdownStep("biome cache", BiomeProfiler::clearCache);
            }
        };
    }

    public static void shutdownStep(String name, Runnable cleanup) {
        try {
            cleanup.run();
        } catch (RuntimeException error) {
            LOGGER.error("Map shutdown failed for {}", name, error);
        }
    }

    @Override
    public RosettaClientEntrypoint clientEntrypoint() {
        return new MapClient();
    }
}
