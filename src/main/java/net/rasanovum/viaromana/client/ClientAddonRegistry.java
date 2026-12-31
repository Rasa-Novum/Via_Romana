package net.rasanovum.viaromana.client;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.addons.builtin.charting.WalkingChartingMode;
import net.rasanovum.viaromana.addons.builtin.destination.teleportmap.TeleportMapDestinationPicker;
import net.rasanovum.viaromana.api.client.ChartingMode;
import net.rasanovum.viaromana.api.client.DestinationPresentationRenderer;
import net.rasanovum.viaromana.api.client.travel.DestinationPicker;
import net.rasanovum.viaromana.api.client.travel.DestinationPickerContext;
import net.rasanovum.viaromana.path.KeyedRegistry;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.travel.cost.TravelCostDestinationPresentationRenderer;

public final class ClientAddonRegistry {
    private static final KeyedRegistry<DestinationPresentationRenderer> DESTINATION_PRESENTATION_RENDERERS = new KeyedRegistry<>(
            "destination presentation renderer", DestinationPresentationRenderer::id);
    private static final Map<NodeType, Integer> NODE_COLORS = new LinkedHashMap<>();
    private static final KeyedRegistry<DestinationPicker> DESTINATION_PICKERS = new KeyedRegistry<>("destination picker",
            DestinationPicker::id);
    private static ChartingMode chartingMode;
    private static boolean initialized;

    private ClientAddonRegistry() {}

    public static void initBuiltIns() {
        if (initialized) return;
        initialized = true;
        registerDestinationPresentationRenderer(new TravelCostDestinationPresentationRenderer());
        setChartingMode(new WalkingChartingMode());
        registerNodeColor(NodeType.TELEPORT, 0xFFFFFF);
        registerNodeColor(NodeType.CHARTING_PREVIEW, 0x00FF00);
        registerDestinationPicker(new TeleportMapDestinationPicker());
    }

    public static void registerDestinationPresentationRenderer(DestinationPresentationRenderer renderer) {
        DESTINATION_PRESENTATION_RENDERERS.replace(renderer);
    }

    public static DestinationPresentationRenderer destinationPresentationRenderer(ResourceLocation id) {
        return DESTINATION_PRESENTATION_RENDERERS.get(id);
    }

    public static void setChartingMode(ChartingMode mode) { chartingMode = mode; }

    public static ChartingMode chartingMode() {
        return chartingMode;
    }

    public static void registerNodeColor(NodeType nodeType, int color) {
        NODE_COLORS.put(nodeType, color);
    }

    public static int nodeColor(NodeType type) {
        return NODE_COLORS.getOrDefault(type, NODE_COLORS.getOrDefault(NodeType.TELEPORT, 0xFFFFFF));
    }

    public static void registerDestinationPicker(DestinationPicker picker) {
        DESTINATION_PICKERS.replace(picker);
    }

    public static boolean onlyTeleportMapPicker() {
        var pickers = DESTINATION_PICKERS.values();
        return pickers.size() == 1 && pickers.iterator().next() instanceof TeleportMapDestinationPicker;
    }

    public static boolean openDestinationPicker(DestinationPickerContext context) {
        return DESTINATION_PICKERS.values().stream()
                .filter(picker -> picker.canOpen(context))
                .min((a, b) -> {
                    int priority = Integer.compare(b.priority(), a.priority());
                    return priority != 0 ? priority : a.id().toString().compareTo(b.id().toString());
                })
                .map(picker -> {
                    picker.open(context);
                    return true;
                })
                .orElse(false);
    }
}
