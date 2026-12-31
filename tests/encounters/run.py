"""Exercise production encounter selection, journeys and XP reservations against small world/transport fakes."""
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
BASE = ROOT / "src/main/java/net/rasanovum/viaromana"
STUBS = {
"net.minecraft.core.particles.ParticleTypes": "public class ParticleTypes { public static final Object ENCHANT = new Object(); }",
"net.minecraft.util.RandomSource": "public class RandomSource extends java.util.Random { public static RandomSource create() { return new RandomSource(); } }",
"net.minecraft.util.Mth": "public class Mth { public static double nextDouble(RandomSource random, double min, double max) { return min + random.nextDouble() * (max - min); } }",
"net.rasanovum.rosetta.util.EntityCompat": """public class EntityCompat {
 public static net.minecraft.server.level.ServerLevel getPlayerServerLevel(net.minecraft.server.level.ServerPlayer player) { return player.level(); }
 public static void displayClientMessage(net.minecraft.server.level.ServerPlayer player, net.minecraft.network.chat.Component message, boolean overlay) { player.sendSystemMessage(message, overlay); }
}""",
"org.jetbrains.annotations.Nullable": "public @interface Nullable {}",
"net.minecraft.core.BlockPos": """public record BlockPos(int x, int y, int z) {
 public double distSqr(BlockPos b) { return Math.pow(x-b.x,2)+Math.pow(y-b.y,2)+Math.pow(z-b.z,2); }
 public long asLong() { return net.rasanovum.nexus.PackedPosition.of(x,y,z); }
}""",
"net.minecraft.world.entity.Entity": "public class Entity {}",
"net.minecraft.world.phys.Vec3": """public record Vec3(double x,double y,double z) {
 public static Vec3 atCenterOf(net.minecraft.core.BlockPos b) { return new Vec3(b.x()+.5,b.y()+.5,b.z()+.5); }
 public double distanceToSqr(Vec3 b) { return Math.pow(x-b.x,2)+Math.pow(y-b.y,2)+Math.pow(z-b.z,2); }
}""",
"net.minecraft.resources.ResourceLocation": "public record ResourceLocation(String value) { public String toString() { return value; } }",
"net.minecraft.network.chat.Component": "public record Component(String key) { public static Component translatable(String key,Object... args) { return new Component(key); } }",
"net.minecraft.server.MinecraftServer": """public class MinecraftServer {
 public final net.minecraft.server.level.ServerLevel world = new net.minecraft.server.level.ServerLevel(this);
 public net.minecraft.server.level.ServerPlayer player;
 public net.minecraft.server.level.ServerLevel overworld() { return world; }
 public MinecraftServer getPlayerList() { return this; }
 public net.minecraft.server.level.ServerPlayer getPlayer(java.util.UUID id) { return player; }
}""",
"net.minecraft.server.level.ServerLevel": """public class ServerLevel {
 public void sendParticles(Object particle, double x, double y, double z, int count, double dx, double dy, double dz, double speed) {}
 public long time;
 public long getGameTime() { return time; }
 final net.minecraft.server.MinecraftServer server;
 public ServerLevel(net.minecraft.server.MinecraftServer server) { this.server=server; }
 public net.minecraft.server.MinecraftServer getServer() { return server; }
}""",
"net.minecraft.world.entity.player.Player": """public abstract class Player {
 public abstract boolean isCreative();
 public abstract boolean isSpectator();
}""",
"net.minecraft.server.level.ServerPlayer": """public class ServerPlayer extends net.minecraft.world.entity.player.Player {
 final java.util.UUID id=java.util.UUID.randomUUID();
 public ServerLevel world; public boolean alive=true; public int experienceLevel=20;
 public net.minecraft.world.phys.Vec3 position=new net.minecraft.world.phys.Vec3(50.5,.5,.5);
 public final java.util.List<String> messages=new java.util.ArrayList<>();
 public ServerPlayer(ServerLevel world) { this.world=world; }
 public java.util.UUID getUUID() { return id; }
 public boolean isAlive() { return alive; }
 public ServerLevel level() { return world; }
 public double getX() { return position.x(); }
 public double getY() { return position.y(); }
 public double getZ() { return position.z(); }
 public net.minecraft.world.phys.Vec3 position() { return position; }
 public java.util.Random getRandom() { return new java.util.Random(42); }
 public void sendSystemMessage(net.minecraft.network.chat.Component c) { messages.add(c.key()); }
 public void sendSystemMessage(net.minecraft.network.chat.Component c, boolean overlay) { messages.add(c.key()); }
 public boolean creative, spectator; public boolean isCreative() { return creative; } public boolean isSpectator() { return spectator; }
 public void giveExperienceLevels(int n) { experienceLevel+=n; }
}""",
"net.rasanovum.viaromana.path.Node": "public record Node(net.minecraft.core.BlockPos getBlockPos) { public long getPos() { return getBlockPos.asLong(); } }",
"net.rasanovum.viaromana.path.PathGraph": "public class PathGraph {}",
"net.rasanovum.viaromana.path.ScopeNetwork": "public class ScopeNetwork {}",
"net.rasanovum.viaromana.ViaRomana": "public class ViaRomana { public static final ViaRomana LOGGER=new ViaRomana(); public void error(String s,Object... args) {} }",
"net.rasanovum.viaromana.travel.TravelRegistry": """public class TravelRegistry {
 public static java.util.List<net.rasanovum.viaromana.api.travel.EncounterApi.TravelEncounter> values=java.util.List.of();
 public static java.util.List<net.rasanovum.viaromana.api.travel.EncounterApi.TravelEncounter> encounters() { return values; }
}""",
"net.rasanovum.viaromana.travel.TravelService": """public class TravelService {
 public static boolean valid=true;
 static boolean canDepart(net.rasanovum.viaromana.api.travel.TravelApi.TravelContext c) { return valid; }
 static boolean canDepart(net.rasanovum.viaromana.api.travel.TravelApi.TravelContext c, net.rasanovum.viaromana.travel.EncounterSelector.Stop stop) { return valid; }
 static boolean canResume(net.rasanovum.viaromana.api.travel.TravelApi.TravelContext c,net.rasanovum.viaromana.path.Node n) { return valid; }
}""",
"net.rasanovum.viaromana.ViaRomanaConfig": "public class ViaRomanaConfig { public static int travel_cost = 0; public static int distance_cost_minimum_levels = 1; }",
"net.rasanovum.viaromana.addons.builtin.transport.fadeteleport.FadeTeleportMovement": """public class FadeTeleportMovement {
 public static int moves; public static boolean succeeds=true;
 public static net.rasanovum.viaromana.path.Node target;
 public static boolean teleport(net.minecraft.server.level.ServerPlayer p,net.rasanovum.viaromana.path.Node n) { moves++; target=n; return succeeds; }
}""",
"net.rasanovum.viaromana.network.packets.TeleportFadeS2C": "public record TeleportFadeS2C(int fadeUpTicks,int holdTicks,int fadeDownTicks,int footstepInterval) {}",
"net.rasanovum.rosetta.network.RosettaNetwork": """public class RosettaNetwork {
 public static int fades; public static int fadeTicks;
 public static void sendToPlayer(net.rasanovum.viaromana.network.packets.TeleportFadeS2C packet,net.minecraft.server.level.ServerPlayer p) { fades++; fadeTicks=packet.fadeUpTicks(); }
}""",
"net.rasanovum.viaromana.util.EffectUtils": """public class EffectUtils {
 public static int applications;
 public static void applyEffect(net.minecraft.server.level.ServerPlayer p,String name) { applications++; }
}""",
}

with tempfile.TemporaryDirectory(prefix="via-romana-encounters-") as temp:
    root = Path(temp)
    sources = []
    for name, body in STUBS.items():
        path = root / (name.replace(".", "/") + ".java")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("package " + name.rsplit(".", 1)[0] + ";\n" + body)
        sources.append(str(path))
    sources += [str(BASE / name) for name in [
        "api/travel/EncounterApi.java", "api/travel/TravelApi.java", "api/travel/RouteApi.java",
        "travel/EncounterSelector.java", "travel/TeleportJourneys.java",
        "travel/cost/TravelCost.java",
    ]]
    sources.append(str(Path(__file__).with_name("EncounterTest.java")))
    sources.append(str(ROOT / "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/PackedPosition.java"))
    subprocess.run([shutil.which("javac"), "--release", "21", "-d", str(root / "classes"), *sources], check=True)
    subprocess.run([shutil.which("java"), "-cp", str(root / "classes"), "EncounterTest"], check=True)
