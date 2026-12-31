package net.rasanovum.viaromana;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.LevelAccessor;
import net.rasanovum.rosetta.entrypoint.RosettaClientEntrypoint;
import net.rasanovum.rosetta.entrypoint.RosettaCommonEntrypoint;
import net.rasanovum.rosetta.event.ServerHooks;
import net.rasanovum.rosetta.network.RosettaNetwork;

import net.rasanovum.viaromana.addons.builtin.passive.speedboost.NodeProximitySpeedEffect;
import net.rasanovum.viaromana.api.charting.ChartingApi;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelCancelReason;
import net.rasanovum.viaromana.command.ViaRomanaCommands;
import net.rasanovum.viaromana.core.LinkHandler;
import net.rasanovum.viaromana.network.ServerRequestValidator;
import net.rasanovum.viaromana.network.packets.DestinationModeS2C;
import net.rasanovum.viaromana.path.DestinationIconAssets;
import net.rasanovum.viaromana.path.PathMaps;
import net.rasanovum.viaromana.travel.TeleportJourneys;
import net.rasanovum.viaromana.travel.TravelRegistry;
import net.rasanovum.cartography.Cartography;

public final class ViaRomanaEntrypoint implements RosettaCommonEntrypoint, ServerHooks.Callbacks {
    @Override
    public ServerHooks.Callbacks serverHooks() {
        return this;
    }

    @Override
    public void onPlayerJoin(ServerPlayer player) {
        NodeProximitySpeedEffect.removeSpeedModifier(player);
        RosettaNetwork.sendToPlayer(new DestinationModeS2C(TravelRegistry.supportsLocalPicker()), player);
    }

    @Override
    public void onPlayerLeave(ServerPlayer player) {
        clearPlayer(player, TravelCancelReason.PLAYER_DISCONNECTED);
    }

    @Override
    public void onServerLevelTick(ServerLevel level) {
        TeleportJourneys.tick(level);
    }

    @Override
    public void onServerStarting(MinecraftServer server) {
        Cartography.start(server);
    }

    @Override
    public void onServerStarted(MinecraftServer server) {
        DestinationIconAssets.load(server);
        ViaRomana.preRenderScopes(server);
    }

    @Override
    public void onServerStopping(MinecraftServer server) {
        DestinationIconAssets.clearServerState();
        PathMaps.clearPersistentAreas();
        TeleportJourneys.clear();
        ServerRequestValidator.clearServer();
    }

    @Override
    public void onDataPackReload(MinecraftServer server) {
        ViaRomana.refreshConfigDependentContent(server);
        DestinationIconAssets.load(server);
    }

    @Override
    public void onPlayerChangedDimension(ServerPlayer player) {
        clearPlayer(player, TravelCancelReason.INTERRUPTED);
    }

    @Override
    public boolean beforeBlockBreak(LevelAccessor world, BlockPos pos, ServerPlayer player) {
        return !LinkHandler.isSignBlock(world, pos) || !LinkHandler.isSignLinked(world, pos) || player.isShiftKeyDown();
    }

    @Override
    public void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        ViaRomanaCommands.register(dispatcher);
    }

    private static void clearPlayer(ServerPlayer player, TravelCancelReason reason) {
        ServerRequestValidator.clearPlayer(player);
        ChartingApi.clearPlayer(player);
        TeleportJourneys.cancel(player, reason);
    }

    @Override
    public RosettaClientEntrypoint clientEntrypoint() {
        return new ViaRomanaClientEntrypoint();
    }
}
