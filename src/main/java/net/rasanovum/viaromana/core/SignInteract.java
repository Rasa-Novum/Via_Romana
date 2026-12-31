package net.rasanovum.viaromana.core;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromana.addons.builtin.destination.teleportmap.MapOpenTiming;
import net.rasanovum.viaromana.api.client.travel.DestinationPickerContext;
import net.rasanovum.viaromana.api.client.travel.DestinationPickerContext.SignTiming;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationOption;
import net.rasanovum.viaromana.client.ClientAddonRegistry;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.network.ServerRequestValidator;
import net.rasanovum.viaromana.network.packets.DestinationRequestC2S;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.path.ScopeNetwork;
import net.rasanovum.viaromana.travel.TravelService;
import net.rasanovum.viaromana.travel.cost.TravelCostDestinationPresentationProvider;
import net.rasanovum.viaromana.util.PathUtils;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class SignInteract {
    private static final long CLICK_DEBOUNCE_MS = 100;
    private static BlockPos lastClickedPos;
    private static long lastClickTime;
    private static boolean localPicker;

    public static void setLocalPicker(boolean enabled) {
        localPicker = enabled;
        lastClickedPos = null;
    }

    public static boolean clicked(Player player, BlockPos blockPos, boolean autoWalkRequested) {
        return clicked(player, blockPos, autoWalkRequested, MapOpenTiming.debugNow());
    }

    private static boolean clicked(Player player, BlockPos blockPos, boolean autoWalkRequested, long interactionAt) {
        if (player.isShiftKeyDown() || !LinkHandler.isSignBlock(player.level(), blockPos)) return false;
        if (PathNetwork.TYPE.deferUntilPublished(() -> {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.player == player && ClientCompat.screen(minecraft) == null) {
                clicked(player, blockPos, autoWalkRequested, interactionAt);
            }
        })) return true;
        PathGraph graph = PathNetwork.TYPE.client();
        ClientGraphContext maps = ClientGraphContext.getInstance();
        boolean ready = maps.readyFor(player.level().dimension());
        Node source = ready ? graph.getNodeBySignPos(blockPos).orElse(null) : null;
        if (ready && source == null) return false;

        long currentTime = System.currentTimeMillis();
        if (blockPos.equals(lastClickedPos) && currentTime - lastClickTime < CLICK_DEBOUNCE_MS) return true;
        lastClickedPos = blockPos.immutable();
        lastClickTime = currentTime;

        var link = localPicker && source != null ? graph.getDestination(source.getPos()).orElse(null) : null;
        ScopeNetwork network = link != null && link.settings().directTarget() == null
                ? graph.getOrDiscoverNetwork(source)
                : null;
        if (network == null) {
            RosettaNetwork.sendToServer(new DestinationRequestC2S(blockPos, autoWalkRequested));
            return true;
        }
        if (!player.isAlive() || PathUtils.isInvalidDimension(player.level())
                || !ServerRequestValidator.canInteract(player, blockPos))
            return true;

        BlockPos departure = source.getBlockPos();
        long checkedAt = MapOpenTiming.debugNow();
        if (ClientAddonRegistry.onlyTeleportMapPicker()) maps.prefetchMapScene(network.id(), departure);
        long discoveryAt = MapOpenTiming.debugNow();
        List<DestinationOption> options = new ArrayList<>();
        long pathfinding = TravelService.visitDestinations(player, graph, source, network,
                (target, metadata, route) -> options.add(DestinationOption.from(target, metadata, route,
                        TravelCostDestinationPresentationProvider.preview(player, route))));
        SignTiming timing = interactionAt == 0L
                ? null
                : new SignTiming(interactionAt, checkedAt - interactionAt, discoveryAt - checkedAt,
                        pathfinding, System.nanoTime() - discoveryAt - pathfinding);
        var picker = new DestinationPickerContext(options, blockPos, departure, network.id(), timing);
        ClientAddonRegistry.openDestinationPicker(picker);
        return true;
    }
}
