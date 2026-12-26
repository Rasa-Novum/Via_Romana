"""Headless regression coverage for live node-proximity speed boost configuration."""
from pathlib import Path
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "build" / "speed-boost-tests"
SOURCES = ROOT / "src" / "main" / "java" / "net" / "rasanovum" / "viaromana"

STUBS = {
    "net/minecraft/resources/ResourceLocation.java": "package net.minecraft.resources; public record ResourceLocation(String id) {}",
    "net/minecraft/core/BlockPos.java": "package net.minecraft.core; public record BlockPos(int x, int y, int z) { public double distSqr(BlockPos other) { long dx=x-other.x, dy=y-other.y, dz=z-other.z; return dx*dx+dy*dy+dz*dz; } }",
    "net/minecraft/world/entity/Entity.java": """package net.minecraft.world.entity;
        import java.util.*; import net.minecraft.core.BlockPos;
        public class Entity { private final UUID id=UUID.randomUUID(); private BlockPos pos=new BlockPos(0, 64, 0); private final List<Entity> passengers=new ArrayList<>();
            public UUID getUUID() { return id; } public BlockPos blockPosition() { return pos; } public List<Entity> getPassengers() { return passengers; } }""",
    "net/minecraft/world/entity/LivingEntity.java": """package net.minecraft.world.entity;
        import net.minecraft.world.entity.ai.attributes.*;
        public class LivingEntity extends Entity { private final AttributeInstance speed=new AttributeInstance(); public AttributeInstance getAttribute(Object attribute) { return speed; } public AttributeInstance speed() { return speed; } }""",
    "net/minecraft/server/level/ServerPlayer.java": """package net.minecraft.server.level;
        import net.minecraft.world.entity.LivingEntity; import net.minecraft.stats.Stats;
        public class ServerPlayer extends LivingEntity { private final PlayerStats stats=new PlayerStats(); public void awardStat(Object stat, int amount) {} public PlayerStats getStats() { return stats; }
            public static class PlayerStats { public int getValue(Object stat) { return 0; } } }""",
    "net/minecraft/world/entity/ai/attributes/Attributes.java": "package net.minecraft.world.entity.ai.attributes; public class Attributes { public static final Object MOVEMENT_SPEED=new Object(); }",
    "net/minecraft/world/entity/ai/attributes/AttributeModifier.java": "package net.minecraft.world.entity.ai.attributes; public record AttributeModifier(String id, double amount) {}",
    "net/minecraft/world/entity/ai/attributes/AttributeInstance.java": """package net.minecraft.world.entity.ai.attributes;
        import java.util.*; public class AttributeInstance { private final Map<String, AttributeModifier> modifiers=new HashMap<>(); public int addCalls, removeCalls;
            public Collection<AttributeModifier> getModifiers() { return modifiers.values(); } public void addTransientModifier(AttributeModifier modifier) { addCalls++; modifiers.put(modifier.id(), modifier); }
            public void remove(String key) { removeCalls++; modifiers.remove(key); } public AttributeModifier get(String key) { return modifiers.get(key); } }""",
    "net/minecraft/stats/Stats.java": "package net.minecraft.stats; public class Stats { public static final Custom CUSTOM=new Custom(); public static class Custom { public Object get(Object stat) { return stat; } } }",
    "net/rasanovum/rosetta/util/RegistryCompat.java": "package net.rasanovum.rosetta.util; import net.minecraft.resources.ResourceLocation; public class RegistryCompat { public static ResourceLocation getLocation(String key) { return new ResourceLocation(key); } }",
    "net/rasanovum/rosetta/util/AttributeCompat.java": """package net.rasanovum.rosetta.util;
        import net.minecraft.world.entity.ai.attributes.*; public class AttributeCompat {
            public static double amount(AttributeModifier modifier) { return modifier.amount(); }
            public static boolean hasModifier(AttributeInstance attribute, String key) { return attribute.get(key) != null; }
            public static void removeModifier(AttributeInstance attribute, String key) { attribute.remove(key); }
            public static AttributeModifier movementSpeedMultiplier(String key, double amount) { return new AttributeModifier(key, amount); }
            public static String canonicalModifierKey(String key) { return key; } public static String modifierKey(AttributeModifier modifier) { return modifier.id(); } }""",
    "net/rasanovum/rosetta/util/EntityCompat.java": "package net.rasanovum.rosetta.util; import net.minecraft.server.level.ServerPlayer; public class EntityCompat { public static void awardAdvancement(ServerPlayer player, String id) {} }",
    "net/rasanovum/viaromana/ViaRomanaConfig.java": "package net.rasanovum.viaromana; public class ViaRomanaConfig { public static volatile int node_distance_minimum=4, path_speed_boost=40; }",
    "net/rasanovum/viaromana/init/StatInit.java": "package net.rasanovum.viaromana.init; public class StatInit { public static final Object DISTANCE_WALKED=new Object(); }",
    "net/rasanovum/nexus/NetworkNode.java": "package net.rasanovum.nexus; public abstract class NetworkNode {}",
    "net/rasanovum/viaromana/path/NodeType.java": "package net.rasanovum.viaromana.path; public class NodeType {}",
    "net/rasanovum/viaromana/path/Node.java": "package net.rasanovum.viaromana.path; public class Node extends net.rasanovum.nexus.NetworkNode { public NodeType getType() { return new NodeType(); } }",
    "net/minecraft/server/level/ServerLevel.java": "package net.minecraft.server.level; public class ServerLevel {}",
}

TEST = """import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.addons.builtin.passive.speedboost.NodeProximitySpeedEffect;
import net.rasanovum.nexus.minecraft.NodeEffect;
import net.rasanovum.viaromana.path.Node;

public final class SpeedBoostTest {
    public static void main(String[] args) {
        NodeProximitySpeedEffect effect = new NodeProximitySpeedEffect();
        ServerPlayer player = new ServerPlayer();
        AttributeInstance attribute = player.speed();
        NodeEffect.Context<Node> context = new NodeEffect.Context<>(player, player, null, null);

        effect.onEnter(context);
        assertAmount(attribute, 0.40D);
        assert attribute.addCalls == 1 && attribute.removeCalls == 1 : "initial application should replace only the keyed modifier";

        effect.onTick(context);
        assert attribute.addCalls == 1 && attribute.removeCalls == 1 : "unchanged configuration must not churn modifiers";

        attribute.remove(NodeProximitySpeedEffect.MODIFIER_KEY);
        effect.onTick(context);
        assertAmount(attribute, 0.40D);
        assert attribute.addCalls == 2 && attribute.removeCalls == 3 : "an externally removed modifier must be restored";

        ViaRomanaConfig.path_speed_boost = 80;
        effect.onTick(context);
        assertAmount(attribute, 0.80D);
        assert attribute.addCalls == 3 && attribute.removeCalls == 4 : "40 to 80 must replace the modifier";

        ViaRomanaConfig.path_speed_boost = 0;
        effect.onTick(context);
        assert attribute.get(NodeProximitySpeedEffect.MODIFIER_KEY) == null : "zero boost must remove the modifier";
        assert attribute.addCalls == 3 && attribute.removeCalls == 5;

        ViaRomanaConfig.path_speed_boost = 40;
        effect.onTick(context);
        assertAmount(attribute, 0.40D);
        assert attribute.addCalls == 4 && attribute.removeCalls == 6 : "zero to 40 must restore the modifier";

        effect.onExit(player);
        assert attribute.get(NodeProximitySpeedEffect.MODIFIER_KEY) == null : "exit must remove the modifier";
        ViaRomanaConfig.path_speed_boost = 40;
        effect.onEnter(context);
        effect.onReset(player);
        assert attribute.get(NodeProximitySpeedEffect.MODIFIER_KEY) == null : "reset must remove the modifier through onExit";
        System.out.println("SpeedBoostTest passed");
    }

    private static void assertAmount(AttributeInstance attribute, double expected) {
        var modifier = attribute.get(NodeProximitySpeedEffect.MODIFIER_KEY);
        assert modifier != null : "expected speed modifier";
        assert modifier.amount() == expected : "expected " + expected + ", got " + modifier.amount();
    }
}
"""

if BUILD.exists():
    shutil.rmtree(BUILD)
for name, source in STUBS.items():
    path = BUILD / "stubs" / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(source, encoding="utf-8")

test = BUILD / "SpeedBoostTest.java"
test.write_text(TEST, encoding="utf-8")
classes = BUILD / "classes"
classes.mkdir(parents=True, exist_ok=True)
subprocess.run([
    "javac", "--release", "17", "-d", str(classes),
    *map(str, (BUILD / "stubs").rglob("*.java")),
    str(SOURCES / "addons" / "builtin" / "passive" / "speedboost" / "NodeProximitySpeedEffect.java"),
    str(ROOT / "artifacts/nexus/src/main/java/net/rasanovum/nexus/minecraft/NodeEffect.java"),
    str(test),
], check=True)
subprocess.run(["java", "-ea", "-cp", str(classes), "SpeedBoostTest"], check=True)
