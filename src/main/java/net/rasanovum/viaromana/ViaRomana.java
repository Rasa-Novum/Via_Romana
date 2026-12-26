package net.rasanovum.viaromana;

import eu.midnightdust.lib.config.MidnightConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.MapSettings;
import net.rasanovum.cartography.map.*;
import net.rasanovum.nexus.minecraft.NetworkEdits;
import net.rasanovum.rosetta.config.ConfigSync;
import net.rasanovum.rosetta.entrypoint.RosettaEntrypoints;
import net.rasanovum.rosetta.registry.RegistrationContext;
import net.rasanovum.viaromana.init.ContentInit;
import net.rasanovum.viaromana.init.StatInit;
import net.rasanovum.viaromana.migration.LegacyConfigMigration;
import net.rasanovum.viaromana.network.PacketRegistration;
import net.rasanovum.viaromana.addons.builtin.pathedit.BuiltInPathEditActions;
import net.rasanovum.viaromana.charting.ChartingService;
import net.rasanovum.viaromana.group.BannerEmblemSupport;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.util.SyncedPngChannel;
import net.rasanovum.viaromana.path.DestinationIconAssets;
import net.rasanovum.viaromana.path.PathMaps;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.tags.TagGenerator;
import net.rasanovum.viaromana.travel.TravelRegistry;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class ViaRomana {
    public static final Logger LOGGER = LogManager.getLogger();
    public static final String MODID = "via_romana";

    public static void log(int level, String message, Object... params) {
        if (ViaRomanaConfig.logging_enum.ordinal() >= level) {
            LOGGER.info(message, params);
        }
    }

    public static void bootstrap(RegistrationContext context, boolean initializeConfig, boolean initializeStats) {
        LOGGER.info("Initializing Via Romana");

        ViaRomanaPermissions.register();
        TerrainStreamService.addSource(PathMaps.SOURCE);
        PathNetwork.registerBuiltIns();
        GroupStore.register();
        NetworkEdits.register(ChartingService.EDIT);
        NetworkEdits.register(BuiltInPathEditActions.EDIT);

        if (initializeConfig) initializeConfig();

        TravelRegistry.initBuiltIns();

        TagGenerator.registerRuneweaverEvents();
        DestinationIconAssets.register();
        SyncedPngChannel.GROUP_EMBLEMS.register();
        BannerEmblemSupport.register();

        PacketRegistration.initCommon();
        ContentInit.register(context);
        if (initializeStats) StatInit.initialize();
        RosettaEntrypoints.register(new ViaRomanaEntrypoint());
    }

    public static synchronized void initializeConfig() {
        if (MidnightConfig.configInstances.containsKey(MODID)) return;
        LegacyConfigMigration.migrateIfPresent();
        MidnightConfig.init(MODID, ViaRomanaConfig.class);
        Cartography.configure(mapSettings());
        ConfigSync.onServerChange(MODID, ViaRomana::refreshConfigDependentContent);
    }

    private static MapSettings mapSettings() {
        return new MapSettings(
                MODID,
                ViaRomanaConfig.display_all_blocks,
                ViaRomanaConfig.map_refresh_interval,
                ViaRomanaConfig.map_color_overrides);
    }

    static void refreshConfigDependentContent(MinecraftServer server) {
        Cartography.reload(server, mapSettings());
        preRenderScopes(server);
    }

    static void preRenderScopes(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            PathMaps.preRenderAllScopes(level);
        }
    }
}
