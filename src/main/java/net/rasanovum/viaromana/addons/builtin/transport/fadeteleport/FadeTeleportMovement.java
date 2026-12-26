package net.rasanovum.viaromana.addons.builtin.transport.fadeteleport;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.travel.EntityIdPattern;
import net.rasanovum.viaromana.travel.TravelRegistry;

public final class FadeTeleportMovement {
    private static final Random RANDOM = new Random();
    private static final double RANGE_WIDTH = 0.4;
    private static final double RANGE_MIN = 0.3;
    private static final int[] LANDING_OFFSETS = {0, 1, -1};

    private FadeTeleportMovement() {}

    public static boolean teleport(ServerPlayer player, Node targetNode) {
        ServerLevel level = EntityCompat.getPlayerServerLevel(player);

        Entity rootVehicle = travelingRoot(player);
        Map<Entity, Entity> parents = new LinkedHashMap<>();
        Map<Entity, List<Entity>> stacks = new LinkedHashMap<>();
        collectEntities(player, rootVehicle, null, rootVehicle, parents, stacks);

        Vec3 landing = findSafePosition(level, stacks.get(rootVehicle), targetNode.getBlockPos());
        if (landing == null) {
            EntityCompat.displayClientMessage(player, Component.translatable("message.via_romana.unsafe"), true);
            return false;
        }

        // Plan all stacks before dismounting so rejected companions keep their riders.
        Map<Entity, Vec3> destinations = new LinkedHashMap<>();
        for (var entry : stacks.entrySet()) {
            List<Entity> stack = entry.getValue();
            Vec3 destination = entry.getKey() == rootVehicle ? landing
                    : companionLanding(level, stack, rootVehicle, landing);
            for (Entity entity : stack) destinations.put(entity, destination);
        }

        // If the traveller cannot move, leave the whole party in place.
        if (!move(player, level, landing)) return false;
        PathNetwork.TYPE.resetEffects(player);
        Set<Entity> moved = new HashSet<>();
        moved.add(player);
        for (var entry : destinations.entrySet()) {
            Entity entity = entry.getKey();
            if (entity == player) continue;
            Entity parent = parents.get(entity);
            if (entry.getValue() != null && (parent == null || moved.contains(parent))
                    && move(entity, level, entry.getValue())) moved.add(entity);
        }
        if (moved.size() != destinations.size()) {
            EntityCompat.displayClientMessage(player, Component.translatable("message.via_romana.companion_left"), true);
        }
        level.getServer().execute(() -> {
            Set<Entity> ridden = new LinkedHashSet<>();
            parents.forEach((child, parent) -> {
                if (parent != null && moved.contains(child) && moved.contains(parent) && child.isAlive() && parent.isAlive()) {
                    EntityCompat.startRiding(child, parent, true);
                    ridden.add(parent);
                }
            });
            // Sync ridden client-controlled vehicles directly so boats snap instead of pulling back.
            if (player.connection != null && player.isPassenger()) {
                Entity vehicle = player.getRootVehicle();
                player.connection.resetPosition();
                for (Entity parent : ridden) {
                    player.connection.send(new ClientboundSetPassengersPacket(parent));
                }
                player.connection.send(moveVehiclePacket(vehicle));
            }
        });
        return true;
    }

    private static ClientboundMoveVehiclePacket moveVehiclePacket(Entity vehicle) {
        //? if >=1.21.2 {
        /*return ClientboundMoveVehiclePacket.fromEntity(vehicle);
        *///?} else {
        return new ClientboundMoveVehiclePacket(vehicle);
        //?}
    }

    private static Entity travelingRoot(ServerPlayer player) {
        for (Entity vehicle = player.getVehicle(); vehicle != null; vehicle = vehicle.getVehicle()) {
            if (!canMoveWith(player, vehicle)) return player;
        }
        return player.getRootVehicle();
    }

    private static Vec3 companionLanding(ServerLevel level, List<Entity> stack, Entity vehicle, Vec3 landing) {
        Entity root = stack.get(0);
        double x = landing.x + root.getX() - vehicle.getX();
        double z = landing.z + root.getZ() - vehicle.getZ();
        BlockPos column = BlockPos.containing(x, landing.y, z);
        Vec3 exact = findSafeInColumn(level, stack, column, x, z);
        return exact != null ? exact : findSafePosition(level, stack, column);
    }

    private static boolean move(Entity entity, ServerLevel level, Vec3 destination) {
        if (entity.isRemoved()) return false;
        // ServerPlayer dismounts during teleport only after NeoForge approves the move.
        if (!(entity instanceof ServerPlayer)) entity.stopRiding();
        entity.ejectPassengers();
        if (!EntityCompat.tryTeleportTo(entity, level, destination.x, destination.y, destination.z,
                entity.getYRot(), entity.getXRot())) return false;
        entity.resetFallDistance();
        return true;
    }

    private static void collectEntities(ServerPlayer traveler, Entity current, Entity parent, Entity root,
                                        Map<Entity, Entity> parents, Map<Entity, List<Entity>> stacks) {
        if (parents.containsKey(current)) return;
        parents.put(current, parent);
        stacks.computeIfAbsent(root, ignored -> new ArrayList<>()).add(current);
        for (Entity passenger : current.getPassengers()) {
            if (canMoveWith(traveler, passenger)) collectEntities(traveler, passenger, current, root, parents, stacks);
        }
        for (var provider : TravelRegistry.companionProviders()) {
            provider.collect(traveler, current, companion -> {
                if (canMoveWith(traveler, companion)) collectEntities(traveler, companion, null, companion, parents, stacks);
            });
        }
    }

    private static Vec3 findSafePosition(ServerLevel level, List<Entity> stack, BlockPos center) {
        BlockPos randomColumn = center.offset(RANDOM.nextInt(3) - 1, 0, RANDOM.nextInt(3) - 1);
        double x = randomColumn.getX() + RANDOM.nextDouble() * RANGE_WIDTH + RANGE_MIN;
        double z = randomColumn.getZ() + RANDOM.nextDouble() * RANGE_WIDTH + RANGE_MIN;
        Vec3 landing = findSafeInColumn(level, stack, randomColumn, x, z);
        if (landing != null) return landing;

        for (int dx : LANDING_OFFSETS) {
            for (int dz : LANDING_OFFSETS) {
                BlockPos column = center.offset(dx, 0, dz);
                landing = findSafeInColumn(level, stack, column, column.getX() + 0.5D, column.getZ() + 0.5D);
                if (landing != null) return landing;
            }
        }
        return null;
    }

    private static Vec3 findSafeInColumn(ServerLevel level, List<Entity> stack, BlockPos column, double x, double z) {
        for (int depth = 0; depth < 5; depth++) {
            BlockPos ground = column.below(depth);
            BlockState state = level.getBlockState(ground);
            if (isHazard(state)) break;
            VoxelShape shape = state.getCollisionShape(level, ground, CollisionContext.empty());
            if (shape.isEmpty()) continue;

            double y = ground.getY() + shape.max(Direction.Axis.Y);
            Entity root = stack.get(0);
            for (Entity entity : stack) {
                // Check riders on foot and at their seat offset, clamped above ground for low seats.
                if (!hasHeadroom(level, entity, x, y, z)) return null;
                if (entity != root) {
                    double seatY = Math.max(y, y + entity.getY() - root.getY());
                    if (!hasHeadroom(level, entity, x + entity.getX() - root.getX(),
                            seatY, z + entity.getZ() - root.getZ())) return null;
                }
            }
            return new Vec3(x, y, z);
        }
        return null;
    }

    private static boolean hasHeadroom(ServerLevel level, Entity entity, double x, double y, double z) {
        AABB box = entity.getDimensions(Pose.STANDING).makeBoundingBox(x, y, z);
        if (level.getBlockCollisions(entity, box).iterator().hasNext()) return false;
        for (BlockPos occupied : BlockPos.betweenClosed(
                new BlockPos.MutableBlockPos(box.minX, Math.nextDown(box.minY), box.minZ),
                new BlockPos.MutableBlockPos(Math.nextDown(box.maxX), Math.nextDown(box.maxY), Math.nextDown(box.maxZ)))) {
            if (isHazard(level.getBlockState(occupied))) return false;
        }
        return true;
    }

    private static boolean isHazard(BlockState state) {
        return state.getFluidState().is(FluidTags.LAVA)
                || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.CACTUS) || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE)
                || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.POINTED_DRIPSTONE);
    }

    private static boolean canMoveWith(ServerPlayer traveler, Entity entity) {
        return entity == traveler || (entity != null && !(entity instanceof ServerPlayer)
                && entity.level() == EntityCompat.getPlayerServerLevel(traveler) && isValidTeleportEntity(entity));
    }

    private static boolean isValidTeleportEntity(Entity entity) {
        String entityType = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        return ViaRomanaConfig.invalid_entities.stream().noneMatch(pattern -> EntityIdPattern.matches(entityType, pattern));
    }
}
