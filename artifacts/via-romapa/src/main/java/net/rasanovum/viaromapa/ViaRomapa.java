package net.rasanovum.viaromapa;

import com.mojang.brigadier.CommandDispatcher;
import eu.midnightdust.lib.config.MidnightConfig;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.cartography.map.TerrainStreamService;
import net.rasanovum.rosetta.entrypoint.*;
import net.rasanovum.rosetta.event.ServerHooks;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.permission.PermissionNode;
import net.rasanovum.rosetta.permission.Permissions;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.viaromapa.client.ViaRomapaClient;
import net.rasanovum.viaromapa.network.ViaRomapaRequestC2S;
import net.rasanovum.viaromapa.network.ViaRomapaResponseS2C;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public final class ViaRomapa implements RosettaCommonEntrypoint, ServerHooks.Callbacks {
    public static final String MOD_ID = "via_romapa";
    public static final Logger LOGGER = LogManager.getLogger();
    private static final PermissionNode RESET_COMMAND = Permissions.register("viaromapa.command.reset", 2);
    private static boolean initialized;

    public static synchronized void initialize() {
        if (initialized) {
            return;
        }
        //? if <26.1 || fabric
        initializeConfig();
        initialized = true;
        RosettaNetwork.Channel channel = RosettaNetwork.channel(MOD_ID);
        channel.serverbound("request_v2", ViaRomapaRequestC2S.class, ViaRomapaRequestC2S::new,
                (packet, player) -> ViaRomapaService.handleRequest(EntityCompat.getPlayerServerLevel(player), player, packet));
        channel.clientbound("response_v3", ViaRomapaResponseS2C.class, ViaRomapaResponseS2C::new,
                (packet, player) -> ViaRomapaClient.handleResponse(packet));
        TerrainStreamService.addSource(ViaRomapaService.SOURCE);
        RosettaEntrypoints.register(new ViaRomapa());
    }

    public static synchronized void initializeConfig() {
        if (MidnightConfig.configInstances.containsKey(MOD_ID)) return;
        MidnightConfig.init(MOD_ID, ViaRomapaConfig.class);
    }

    @Override
    public ServerHooks.Callbacks serverHooks() {
        return this;
    }

    @Override
    public void onServerLevelTick(ServerLevel level) {
        ViaRomapaService.tick(level);
    }

    @Override
    public void onPlayerJoin(ServerPlayer player) {
        ViaRomapaService.prewarmAround(EntityCompat.getPlayerServerLevel(player), player);
    }

    @Override
    public void onPlayerLeave(ServerPlayer player) {
        ViaRomapaService.flush(EntityCompat.getPlayerServerLevel(player).getServer(), player.getUUID());
        ViaRomapaService.clear(player);
    }

    @Override
    public void onPlayerChangedDimension(ServerPlayer player) {
        ViaRomapaService.flush(EntityCompat.getPlayerServerLevel(player).getServer(), player.getUUID());
        ViaRomapaService.prewarmAround(EntityCompat.getPlayerServerLevel(player), player);
    }

    @Override
    public void onServerStopping(MinecraftServer server) {
        ViaRomapaService.stop(server);
    }

    @Override
    public void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("viaromapa")
                .requires(RESET_COMMAND::test)
                .then(Commands.literal("reset")
                        .executes(context -> {
                            CommandSourceStack source = context.getSource();
                            sendSuccess(source, Component.translatable("command.via_romapa.resetting"));
                            ViaRomapaService.resetDimension(source.getLevel()).whenCompleteAsync((unused, error) -> {
                                if (error == null) {
                                    sendSuccess(source, Component.translatable("command.via_romapa.reset_complete"));
                                } else {
                                    source.sendFailure(Component.translatable("command.via_romapa.reset_failed"));
                                }
                            }, source.getLevel().getServer());
                            return 1;
                        })));
    }

    private static void sendSuccess(CommandSourceStack source, Component message) {
        //? if <1.20 {
        /*source.sendSuccess(message, true);
        *///?} else {
        source.sendSuccess(() -> message, true);
        //?}
    }

    @Override
    public RosettaClientEntrypoint clientEntrypoint() {
        return new ViaRomapaClient();
    }
}
