"""Exercise production companion collection with narrow Minecraft and loader fakes."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
BASE = ROOT / "src/main/java/net/rasanovum/viaromana/travel"
STUBS = {
    "net.minecraft.core.registries.BuiltInRegistries": """public class BuiltInRegistries {
        public static final BuiltInRegistries ENTITY_TYPE = new BuiltInRegistries();
        public String getKey(String id) { return id; }
    }""",
    "net.minecraft.nbt.CompoundTag": """public class CompoundTag extends java.util.HashMap<String, Object> {}""",
    "net.minecraft.world.phys.AABB": """public class AABB {
        public double minX, minY, minZ, maxX, maxY, maxZ;
        public AABB inflate(double amount) { return this; }
    }""",
    "net.minecraft.world.phys.Vec3": """public class Vec3 {
        public final double x, y, z;
        public Vec3(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
    }""",
    "net.minecraft.world.entity.Pose": "public enum Pose { STANDING }",
    "net.minecraft.core.BlockPos": """public class BlockPos {
        private final int x, y, z;
        public BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
        public int getX() { return x; }
        public int getY() { return y; }
        public int getZ() { return z; }
        public BlockPos below(int d) { return offset(0, -d, 0); }
        public BlockPos offset(int i, int j, int k) { return new BlockPos(x+i, y+j, z+k); }
        public static BlockPos containing(double x, double y, double z) { return new MutableBlockPos(x,y,z); }
        public static class MutableBlockPos extends BlockPos {
            public MutableBlockPos(double x, double y, double z) { super((int)Math.floor(x), (int)Math.floor(y), (int)Math.floor(z)); }
        }
        public static java.util.List<BlockPos> betweenClosed(BlockPos a, BlockPos b) { return java.util.List.of(a, b); }
    }""",
    "net.minecraft.core.Direction": "public class Direction { public enum Axis { Y } }",
    "net.minecraft.tags.FluidTags": "public class FluidTags { public static final int LAVA = 1; }",
    "net.minecraft.world.level.block.Blocks": """public enum Blocks {
        FIRE, SOUL_FIRE, CACTUS, MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE, SWEET_BERRY_BUSH, WITHER_ROSE, POWDER_SNOW, POINTED_DRIPSTONE
    }""",
    "net.minecraft.world.phys.shapes.CollisionContext": "public class CollisionContext { public static Object empty() { return null; } }",
    "net.minecraft.world.phys.shapes.VoxelShape": """public record VoxelShape(boolean isEmpty) {
        public double max(Object axis) { return 1; }
    }""",
    "net.minecraft.world.level.block.state.BlockState": """import net.minecraft.core.BlockPos;
        import net.minecraft.world.phys.shapes.VoxelShape;
        public class BlockState {
            public BlockState getFluidState() { return this; }
            public boolean is(Object block) { return false; }
            public VoxelShape getCollisionShape(Object world, BlockPos pos, Object context) { return new VoxelShape(pos.getY() != 64); }
        }""",
    "net.minecraft.network.chat.Component": "public class Component { public static String translatable(String key) { return key; } }",
    "net.rasanovum.viaromana.ViaRomanaConfig": """public class ViaRomanaConfig {
        public static final java.util.List<String> invalid_entities = java.util.List.of();
    }""",
    "net.rasanovum.viaromana.path.PathNetwork": """public class PathNetwork {
        public static final PathNetwork TYPE = new PathNetwork();
        public void resetEffects(Object player) {}
    }""",
    "net.rasanovum.viaromana.path.Node": "public record Node(net.minecraft.core.BlockPos getBlockPos) {}",
    "net.rasanovum.viaromana.travel.TravelRegistry": """import net.minecraft.server.level.ServerPlayer;
        import net.minecraft.world.entity.Entity;
        public class TravelRegistry {
            public interface Provider { void collect(ServerPlayer player, Entity entity, java.util.function.Consumer<Entity> companions); }
            public static java.util.List<Provider> companionProviders() { return java.util.List.of(CompanionEntities::collectLeashedMobs); }
        }""",
    "net.minecraft.world.entity.Entity": """public class Entity {
        public String type = "minecraft:horse"; public int saves; public Entity cart;
        public net.minecraft.server.level.ServerLevel world;
        public double x, y, z, width = 0.6, height = 1.8;
        public boolean veto, moved;
        public Entity vehicle;
        public java.util.List<Entity> passengers = new java.util.ArrayList<>();
        public java.util.List<Entity> getPassengers() { return passengers; }
        public Entity getVehicle() { return vehicle; }
        public Entity getRootVehicle() { return vehicle == null ? this : vehicle.getRootVehicle(); }
        public void stopRiding() { if (vehicle != null) vehicle.passengers.remove(this); vehicle = null; }
        public void ejectPassengers() { java.util.List.copyOf(passengers).forEach(Entity::stopRiding); }
        public void resetFallDistance() {}
        public boolean isRemoved() { return false; }
        public boolean isAlive() { return true; }
        public double getX() { return x; }
        public double getY() { return y; }
        public double getZ() { return z; }
        public float getXRot() { return 0; }
        public float getYRot() { return 0; }
        public net.minecraft.server.level.ServerLevel level() { return world; }
        public Entity getDimensions(Pose pose) { return this; }
        public net.minecraft.world.phys.AABB makeBoundingBox(double x, double y, double z) {
            var box = getBoundingBox();
            box.minX = x - width/2; box.maxX = x + width/2;
            box.minZ = z - width/2; box.maxZ = z + width/2;
            box.minY = y; box.maxY = y + height;
            return box;
        }
        public net.minecraft.nbt.CompoundTag data = new net.minecraft.nbt.CompoundTag();
        public String getType() { return type; }
        public net.minecraft.world.phys.AABB getBoundingBox() { return new net.minecraft.world.phys.AABB(); }
        public net.minecraft.nbt.CompoundTag saveWithoutId(net.minecraft.nbt.CompoundTag tag) { saves++; tag.putAll(data); return tag; }
    }""",
    "net.minecraft.world.entity.Mob": """public class Mob extends Entity {
        public Entity holder;
        public Entity getLeashHolder() { return holder; }
    }""",
    "net.minecraft.server.level.ServerLevel": """import java.util.*; import java.util.function.Predicate;
        import net.minecraft.world.entity.*; import net.minecraft.world.phys.AABB;
        public class ServerLevel {
            public double clearance = 10, opening = 10;
            public java.util.concurrent.Executor getServer() { return Runnable::run; }
            public net.minecraft.world.level.block.state.BlockState getBlockState(Object pos) {
                return new net.minecraft.world.level.block.state.BlockState();
            }
            public List<Object> getBlockCollisions(Entity e, AABB box) {
                return box.maxY > 65 + clearance || box.maxX - box.minX > opening ? List.of(e) : List.of();
            }
            public final Map<UUID, Entity> entities = new HashMap<>();
            public <T extends Entity> List<T> getEntitiesOfClass(Class<T> type, AABB box, Predicate<? super T> filter) {
                return entities.values().stream().filter(type::isInstance).map(type::cast).filter(filter).toList();
            }
            public Entity getEntity(UUID uuid) { return entities.get(uuid); }
        }""",
    "net.minecraft.server.level.ServerPlayer": """public class ServerPlayer extends net.minecraft.world.entity.Entity {
        public final ServerLevel level = new ServerLevel();
        public ServerPlayer() { world = level; }
    }""",
    "net.rasanovum.rosetta.loaders.Platform": """public class Platform {
        public static final Platform INSTANCE = new Platform();
        public final java.util.Set<String> mods = new java.util.HashSet<>();
        public boolean isModLoaded(String mod) { return mods.contains(mod); }
    }""",
    "net.rasanovum.rosetta.nbt.NbtCompat": """import java.util.UUID; import net.minecraft.nbt.CompoundTag;
        public class NbtCompat {
            public static CompoundTag getCompound(CompoundTag tag, String key) {
                return tag.get(key) instanceof CompoundTag value ? value : new CompoundTag();
            }
            public static UUID getUUID(CompoundTag tag, String key) { return tag.get(key) instanceof UUID id ? id : null; }
        }""",
    "net.rasanovum.rosetta.util.EntityCompat": """import net.minecraft.server.level.*;
        import net.minecraft.world.entity.Entity;
        public class EntityCompat {
            public static ServerLevel getPlayerServerLevel(ServerPlayer player) { return player.level; }
            public static void displayClientMessage(ServerPlayer p, String message, boolean bar) {}
            public static boolean tryTeleportTo(Entity e, ServerLevel level, double x, double y, double z, float yaw, float pitch) {
                if (e.veto) return false;
                if (e instanceof ServerPlayer) e.stopRiding();
                e.x = x; e.y = y; e.z = z; e.moved = true;
                return true;
            }
            public static void startRiding(Entity child, Entity parent, boolean force) {
                parent.passengers.add(child);
                child.vehicle = parent;
            }
        }""",
    "net.rasanovum.viaromana.integration.carts.CartCompat": """import net.minecraft.world.entity.Entity;
        public class CartCompat {
            public static boolean loaded;
            public static boolean isLoaded() { return loaded; }
            public static Entity getPulledCart(Entity entity) { return entity.cart; }
        }""",
}

with tempfile.TemporaryDirectory(prefix="via-romana-companions-") as temp:
    root = Path(temp)
    sources = [BASE / "CompanionEntities.java", BASE / "EntityIdPattern.java", Path(__file__).with_name("CompanionEntitiesTest.java")]
    sources.append(BASE.parent / "addons/builtin/transport/fadeteleport/FadeTeleportMovement.java")
    for name, body in STUBS.items():
        path = root / (name.replace(".", "/") + ".java")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("package " + name.rsplit(".", 1)[0] + ";\n" + body, encoding="utf-8")
        sources.append(path)
    subprocess.run(["javac", "--release", "17", "-d", str(root / "classes"), *map(str, sources)], check=True)
    subprocess.run(["java", "-ea", "-cp", str(root / "classes"), "net.rasanovum.viaromana.travel.CompanionEntitiesTest"], check=True)
