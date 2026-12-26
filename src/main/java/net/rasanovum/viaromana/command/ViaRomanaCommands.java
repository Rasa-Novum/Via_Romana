package net.rasanovum.viaromana.command;

import net.rasanovum.viaromana.path.PathMaps;
import eu.midnightdust.lib.config.MidnightConfig;
import net.rasanovum.rosetta.permission.PermissionNode;
import net.rasanovum.viaromana.ViaRomanaPermissions;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.path.PathGraph;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.BoolArgumentType;
import net.minecraft.commands.arguments.GameProfileArgument;

import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.network.packets.OpenGroupLedgerS2C;
import net.rasanovum.viaromana.path.PathNetwork;

import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

public class ViaRomanaCommands {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal(ViaRomana.MODID)
                .then(Commands.literal("groups")
                        .executes(ViaRomanaCommands::openGroupsLedger))
                .then(adminLiteral("paths", ViaRomanaPermissions.PATHS_COMMAND)
                        .then(Commands.literal("clear")
                                .executes(ViaRomanaCommands::clearAllPath))
                        .then(Commands.literal("claim")
                                .then(Commands.argument("player", GameProfileArgument.gameProfile())
                                        .executes(ctx -> convertOwnership(ctx, false))
                                        .then(Commands.argument("overwrite", BoolArgumentType.bool())
                                                .executes(ctx -> convertOwnership(ctx, BoolArgumentType.getBool(ctx, "overwrite")))))))
                .then(adminLiteral("map", ViaRomanaPermissions.MAP_COMMAND)
                        .then(Commands.literal("refresh")
                                .executes(ViaRomanaCommands::regenerateMaps)
                                .then(Commands.literal("terrain")
                                        .executes(ViaRomanaCommands::regenerateMaps))
                                .then(Commands.literal("biomes")
                                        .executes(ViaRomanaCommands::regenerateBiomes))))
                .then(adminLiteral("config", ViaRomanaPermissions.CONFIG_COMMAND)
                        .then(Commands.literal("reload")
                                .executes(ctx -> reloadConfig(ctx.getSource()))));
        dispatcher.register(root);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> adminLiteral(String name, PermissionNode node) {
        return Commands.literal(name).requires(node::test);
    }

    private static int openGroupsLedger(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        ViaRomanaPermissions.sync(player);
        GroupStore.syncToPlayer(player);
        RosettaNetwork.sendToPlayer(new OpenGroupLedgerS2C(), player);
        return 1;
    }

    private static int clearAllPath(CommandContext<CommandSourceStack> context) {
        ServerLevel level = context.getSource().getLevel();

        PathGraph graph = PathNetwork.TYPE.server(level);
        int count = graph.size();
        graph.clear();
        context.getSource().sendSuccess(() -> Component.literal("Cleared all path data (" + count + " nodes, server + all clients)"), true);
        return count;
    }

    private static int convertOwnership(CommandContext<CommandSourceStack> context, boolean overwrite) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        var profiles = GameProfileArgument.getGameProfiles(context, "player");
        if (profiles.size() != 1) {
            source.sendFailure(Component.translatable("command.via_romana.ownership_single_player"));
            return 0;
        }

        //? if >=26.1 {
        /*var profile = profiles.iterator().next();
        UUID profileId = profile.id();
        String profileName = profile.name();
        *///?} else {
        GameProfile profile = profiles.iterator().next();
        UUID profileId = profile.getId();
        String profileName = profile.getName();
        //?}
        ServerLevel level = source.getLevel();
        int claimed = PathNetwork.TYPE.server(level).claimNodes(profileId, overwrite);

        source.sendSuccess(() -> Component.translatable("command.via_romana.ownership_converted", claimed, profileName), true);
        return claimed;
    }

    private static int regenerateMaps(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        return refresh(source, "command.via_romana.regenerating_chunks", "command.via_romana.maps_regenerated",
                () -> PathMaps.refreshAllScopes(source.getLevel()));
    }

    private static int regenerateBiomes(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        return refresh(source, "command.via_romana.regenerating_biomes", "command.via_romana.biomes_regenerated",
                () -> PathMaps.refreshBiomes(source.getLevel().getServer()));
    }

    private static int refresh(CommandSourceStack source, String starting, String success,
                               Supplier<CompletableFuture<Void>> prepare) {
        source.sendSuccess(() -> Component.translatable(starting), true);
        CompletableFuture<Void> preparation;
        try {
            preparation = prepare.get();
        } catch (RuntimeException error) {
            preparation = CompletableFuture.failedFuture(error);
        }
        preparation.whenCompleteAsync((unused, error) -> {
            if (error == null) {
                source.sendSuccess(() -> Component.translatable(success), true);
            } else if (error instanceof CancellationException
                    || error instanceof CompletionException && error.getCause() instanceof CancellationException) {
                source.sendSuccess(() -> Component.translatable("command.via_romana.refresh_cancelled"), false);
            } else {
                ViaRomana.LOGGER.error("Map refresh failed", error);
                source.sendFailure(Component.translatable("command.via_romana.refresh_failed"));
            }
        }, source.getLevel().getServer());
        return 1;
    }

    private static int reloadConfig(CommandSourceStack source) {
        MidnightConfig.configInstances.get(ViaRomana.MODID).loadValuesFromJson();
        ViaRomanaPermissions.syncAll(source.getLevel().getServer());
        source.sendSuccess(() -> Component.translatable("command.via_romana.config_reloaded"), true);
        return 1;
    }
}
