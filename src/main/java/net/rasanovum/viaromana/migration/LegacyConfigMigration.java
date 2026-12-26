package net.rasanovum.viaromana.migration;

import com.google.gson.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.function.Function;
import net.rasanovum.viaromana.ViaRomana;

public final class LegacyConfigMigration {
    private LegacyConfigMigration() {}

    public static boolean migrateIfPresent() {
        try {
            //? if fabric {
            Path directory = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir();
            //?}
            //? if neoforge {
            /*Path directory = net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get();
            *///?}
            //? if forge {
            /*Path directory = net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get();
            *///?}
            return migrate(directory.resolve("via_romana.json"));
        } catch (RuntimeException e) {
            ViaRomana.LOGGER.warn("Could not locate Via Romana config", e);
            return false;
        }
    }

    public static boolean migrate(Path configFile) {
        try {
            if (configFile == null || !Files.isRegularFile(configFile)) return false;
            JsonElement root = JsonParser.parseString(Files.readString(configFile, StandardCharsets.UTF_8));
            if (!root.isJsonObject()) return false;
            JsonObject json = root.getAsJsonObject();
            boolean changed = rename(json, "travel_fatigue_cooldown", "travel_fatigue", value -> scaledInt(value, 1.0D, 120));
            changed |= rename(json, "fast_movement_speed", "path_speed_boost", value -> scaledInt(value, 100.0D, 100));
            changed |= rename(json, "enable_remote_map_access", "remote_map_access", value -> value.isBoolean() ? value : null);
            if (!changed) return false;

            writeConfig(configFile, json);
            ViaRomana.LOGGER.info("Migrated legacy Via Romana settings in {}", configFile);
            return true;
        } catch (IOException | RuntimeException e) {
            ViaRomana.LOGGER.warn("Could not migrate Via Romana config {}", configFile, e);
            return false;
        }
    }

    private static JsonPrimitive scaledInt(JsonPrimitive value, double scale, int max) {
        if (!value.isNumber()) return null;
        double numeric = value.getAsDouble();
        if (!Double.isFinite(numeric)) return null;
        return new JsonPrimitive((int) Math.max(0, Math.min(max, Math.round(numeric * scale))));
    }

    private static boolean rename(JsonObject json, String oldKey, String newKey, Function<JsonPrimitive, JsonPrimitive> convert) {
        JsonElement old = json.get(oldKey);
        if (old == null || !old.isJsonPrimitive() || json.has(newKey)) return false;
        JsonPrimitive value = convert.apply(old.getAsJsonPrimitive());
        if (value == null) return false;
        json.add(newKey, value);
        json.remove(oldKey);
        return true;
    }

    private static void writeConfig(Path file, JsonObject json) throws IOException {
        Path temp = Files.createTempFile(file.toAbsolutePath().getParent(), "via_romana", ".tmp");
        try {
            Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(json), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
