"""Run the production graph and node effect lifecycle with small game-entity boundaries."""
from pathlib import Path
import os
import subprocess

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "build/node-effect-tests"
STUBS = {
    "net/minecraft/resources/ResourceLocation.java": "package net.minecraft.resources; public record ResourceLocation(String id) {}",
    "net/minecraft/core/BlockPos.java": """package net.minecraft.core;
        public record BlockPos(int x, int y, int z) {
            public long asLong() { return net.rasanovum.nexus.PackedPosition.of(x, y, z); }
        }""",
    "net/minecraft/world/entity/Entity.java": """package net.minecraft.world.entity;
        import java.util.UUID; import net.minecraft.core.BlockPos;
        public class Entity {
            private final UUID id;
            public final String name; public BlockPos position = new BlockPos(0, 64, 0);
            public Entity(String name) { this(name, UUID.randomUUID()); }
            public Entity(String name, UUID id) { this.name = name; this.id = id; }
            public UUID getUUID() { return id; } public BlockPos blockPosition() { return position; }
        }""",
    "net/minecraft/server/level/ServerLevel.java": "package net.minecraft.server.level; public class ServerLevel {}",
    "net/minecraft/server/level/ServerPlayer.java": """package net.minecraft.server.level;
        import java.util.UUID; import net.minecraft.world.entity.Entity;
        public class ServerPlayer extends Entity {
            public Entity vehicle;
            public boolean alive = true, removed, spectator;
            public final ServerLevel level;
            public ServerPlayer(String name) { this(name, UUID.randomUUID(), new ServerLevel()); }
            public ServerPlayer(String name, UUID id, ServerLevel level) { super(name, id); this.level = level; }
            public Entity getVehicle() { return vehicle; }
            public boolean isAlive() { return alive; }
            public boolean isRemoved() { return removed; }
            public boolean isSpectator() { return spectator; }
        }""",
    "net/rasanovum/nexus/minecraft/NetworkRuntime.java": """package net.rasanovum.nexus.minecraft;
        final class NetworkRuntime {
            static final Logger LOGGER = new Logger();
            static final class Logger { void warn(String message, Object... args) {} }
        }""",
    "net/rasanovum/rosetta/util/EntityCompat.java": """package net.rasanovum.rosetta.util;
        import net.minecraft.server.level.*;
        public class EntityCompat { public static ServerLevel getPlayerServerLevel(ServerPlayer player) { return player.level; } }
        """,
}
sources = []
for name, content in STUBS.items():
    path = BUILD / "stubs" / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    sources.append(path)
sources.extend((ROOT / "artifacts/nexus/core/src/main/java").rglob("*.java"))
sources.extend(ROOT / "artifacts/nexus/src/main/java/net/rasanovum/nexus/minecraft" / name
               for name in ["NodeEffects.java", "NodeEffect.java"])
sources.append(ROOT / "tests/core/NodeEffectsTest.java")
fastutil_jars = [
    jar for jar in sorted(Path.home().glob(".gradle/caches/modules-2/files-2.1/it.unimi.dsi/fastutil/*/*/fastutil-*.jar"))
    if not jar.name.endswith(("-sources.jar", "-javadoc.jar"))
]
if not fastutil_jars:
    raise FileNotFoundError("Could not locate fastutil jar in Gradle cache")
fastutil = fastutil_jars[-1]
local_fastutil = BUILD / "fastutil.jar"
if not local_fastutil.exists():
    local_fastutil.write_bytes(fastutil.read_bytes())
classes = BUILD / "classes"
classes.mkdir(parents=True, exist_ok=True)
subprocess.run(["javac", "--release", "17", "-cp", str(local_fastutil), "-d", str(classes), *map(str, sources)], check=True)
subprocess.run(["java", "-ea", "-cp", os.pathsep.join(map(str, [classes, local_fastutil])),
                "net.rasanovum.nexus.minecraft.NodeEffectsTest"], check=True)
