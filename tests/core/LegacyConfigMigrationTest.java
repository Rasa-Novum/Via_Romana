import com.google.gson.JsonParser;
import net.rasanovum.viaromana.migration.LegacyConfigMigration;
import java.nio.file.Files;
import java.nio.file.Path;

public class LegacyConfigMigrationTest {
    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        Path directory = Files.createTempDirectory("legacy-config");
        Path file = directory.resolve("via_romana.json");
        try {
            check(!LegacyConfigMigration.migrate(null));
            check(!LegacyConfigMigration.migrate(file));
            verifyMigration(file, """
                    {"travel_fatigue_cooldown":12,"fast_movement_speed":0.65,"enable_remote_map_access":false,"other":1}
                    """, """
                    {"travel_fatigue":12,"path_speed_boost":65,"remote_map_access":false,"other":1}
                    """);
            verifyMigration(file, """
                    {"travel_fatigue_cooldown":999,"fast_movement_speed":2.5}
                    """, """
                    {"travel_fatigue":120,"path_speed_boost":100}
                    """);
            verifyMigration(file, """
                    {"travel_fatigue_cooldown":-1,"fast_movement_speed":-0.2}
                    """, """
                    {"travel_fatigue":0,"path_speed_boost":0}
                    """);
            verifyUnchanged(file, """
                    {"travel_fatigue_cooldown":12,"fast_movement_speed":0.65,"enable_remote_map_access":false,
                     "travel_fatigue":2,"path_speed_boost":45,"remote_map_access":true}
                    """);
            verifyUnchanged(file, """
                    {"travel_fatigue_cooldown":"12","fast_movement_speed":1e400,"enable_remote_map_access":"false"}
                    """);
            verifyUnchanged(file, "{");
            verifyUnchanged(file, "[]");
        } finally {
            Files.deleteIfExists(file);
            Files.delete(directory);
        }
        System.out.println("LegacyConfigMigrationTest passed: 2.x config renames, clamping, idempotency, malformed input");
    }

    private static void verifyMigration(Path file, String input, String expected) throws Exception {
        Files.writeString(file, input);
        check(LegacyConfigMigration.migrate(file));
        String output = Files.readString(file);
        check(JsonParser.parseString(expected).equals(JsonParser.parseString(output)));
        check(!LegacyConfigMigration.migrate(file));
        check(output.equals(Files.readString(file)));
    }

    private static void verifyUnchanged(Path file, String input) throws Exception {
        Files.writeString(file, input);
        check(!LegacyConfigMigration.migrate(file));
        check(input.equals(Files.readString(file)));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
