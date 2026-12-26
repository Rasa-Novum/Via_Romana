package net.rasanovum.viaromana.travel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.viaromana.addons.builtin.transport.fadeteleport.FadeTeleportMovement;
import net.rasanovum.viaromana.path.Node;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.rasanovum.rosetta.loaders.Platform;
import net.rasanovum.viaromana.integration.carts.CartCompat;

public final class CompanionEntitiesTest {
    public static void main(String[] args) {
        assert EntityIdPattern.matches("trotting_wagons:wagon", "trotting_wagons:*");
        assert EntityIdPattern.matches("minecraft:horse", "minecraft:horse");
        assert !EntityIdPattern.matches("trotting_wagons_extra:wagon", "trotting_wagons:*");
        assert !EntityIdPattern.matches("minecraft:horse", "minecraft:hors*");
        assert !EntityIdPattern.matches("minecraft:horse", "*");
        assert !EntityIdPattern.matches("minecraft:horse", null);

        ServerPlayer traveler = new ServerPlayer();
        traveler.type = "minecraft:player";
        Entity wagon = new Entity();
        wagon.type = "trotting_wagons:wagon";
        Mob left = new Mob();
        Mob right = new Mob();
        UUID wagonId = UUID.randomUUID();
        UUID leftId = UUID.randomUUID();
        UUID rightId = UUID.randomUUID();
        traveler.level.entities.put(wagonId, wagon);
        traveler.level.entities.put(leftId, left);
        traveler.level.entities.put(rightId, right);
        wagon.data.put("leftHorse", leftId);
        wagon.data.put("rightHorse", rightId);
        CompoundTag forgeData = new CompoundTag();
        forgeData.put("tm_wagon:pulling_cart", wagonId);
        traveler.data.put("ForgeData", forgeData);
        List<CompanionEntities.NbtLink> links = List.of(
                new CompanionEntities.NbtLink("trotting_wagons", "trotting_wagons:*", "leftHorse"),
                new CompanionEntities.NbtLink("trotting_wagons", "trotting_wagons:*", "rightHorse"),
                new CompanionEntities.NbtLink("tm_wagon", "minecraft:player", "NeoForgeData", "tm_wagon:pulling_cart"),
                new CompanionEntities.NbtLink("tm_wagon", "minecraft:player", "ForgeData", "tm_wagon:pulling_cart"),
                new CompanionEntities.NbtLink("tm_wagon", "minecraft:player", "tm_wagon:entity_data", "tm_wagon:pulling_cart"));

        List<Entity> companions = new ArrayList<>();
        CompanionEntities.collectLinkedEntities(traveler, traveler, links, companions::add);
        assert traveler.saves == 0 && companions.isEmpty();
        CompanionEntities.collectLinkedEntities(traveler, wagon, links, companions::add);
        assert wagon.saves == 0 && companions.isEmpty();

        Platform.INSTANCE.mods.add("trotting_wagons");
        CompanionEntities.collectLinkedEntities(traveler, wagon, links, companions::add);
        assert wagon.saves == 1 && companions.equals(List.of(left, right));
        companions.clear();

        Platform.INSTANCE.mods.add("tm_wagon");
        CompanionEntities.collectLinkedEntities(traveler, traveler, links, companions::add);
        assert traveler.saves == 1 && companions.equals(List.of(wagon));
        companions.clear();

        CompoundTag fabricData = new CompoundTag();
        fabricData.put("tm_wagon:pulling_cart", wagonId);
        traveler.data.clear();
        traveler.data.put("tm_wagon:entity_data", fabricData);
        CompanionEntities.collectLinkedEntities(traveler, traveler, companions::add);
        assert traveler.saves == 2 && companions.equals(List.of(wagon));
        companions.clear();

        traveler.data.clear();
        traveler.data.put("NeoForgeData", forgeData);
        CompanionEntities.collectLinkedEntities(traveler, traveler, links, companions::add);
        assert traveler.saves == 3 && companions.equals(List.of(wagon));
        companions.clear();

        forgeData.put("tm_wagon:pulling_cart", UUID.randomUUID());
        CompanionEntities.collectLinkedEntities(traveler, traveler, links, companions::add);
        assert traveler.saves == 4 && companions.isEmpty();

        left.holder = wagon;
        right.holder = traveler;
        CompanionEntities.collectLeashedMobs(traveler, wagon, companions::add);
        assert companions.equals(List.of(left));
        companions.clear();

        traveler.cart = wagon;
        CompanionEntities.collectPulledCart(traveler, traveler, companions::add);
        assert companions.isEmpty();
        CartCompat.loaded = true;
        CompanionEntities.collectPulledCart(traveler, traveler, companions::add);
        assert companions.equals(List.of(wagon));
        safeLandingsAndVetoes();
        System.out.println("Companion collection, landing and cancellation tests passed");
    }

    private static void safeLandingsAndVetoes() {
        Node target = new Node(new BlockPos(100, 64, 100));
        ServerPlayer player = new ServerPlayer();
        Mob horse = new Mob();
        horse.world = player.level;
        horse.width = 1.4;
        horse.holder = player;
        player.level.entities.put(UUID.randomUUID(), horse);
        player.level.opening = 1;
        assert FadeTeleportMovement.teleport(player, target);
        assert player.moved && !horse.moved : "wide companion moved into a player-only column";

        player.level.opening = 3;
        player.level.clearance = 2;
        Entity rider = new Entity();
        rider.world = player.level;
        rider.y = 1.5;
        EntityCompat.startRiding(rider, horse, true);
        assert FadeTeleportMovement.teleport(player, target);
        assert !horse.moved && !rider.moved && rider.vehicle == horse : "low ceiling split an unsafe stack";

        player.level.clearance = 5;
        player.veto = true;
        assert !FadeTeleportMovement.teleport(player, target) : "canceled player movement reported success";
        assert !horse.moved && !rider.moved && rider.vehicle == horse;
        player.veto = false;
        rider.veto = true;
        assert FadeTeleportMovement.teleport(player, target);
        assert horse.moved && !rider.moved && rider.vehicle == null : "failed rider remounted remotely";

        ServerPlayer mounted = new ServerPlayer();
        Entity mount = new Entity();
        mount.world = mounted.level;
        mounted.y = 1.5;
        mounted.level.clearance = 2;
        EntityCompat.startRiding(mounted, mount, true);
        assert !FadeTeleportMovement.teleport(mounted, target);
        assert !mounted.moved && !mount.moved && mounted.vehicle == mount : "unsafe traveler stack was changed";
        mounted.level.clearance = 5;
        mounted.veto = true;
        assert !FadeTeleportMovement.teleport(mounted, target);
        assert mounted.vehicle == mount && !mount.moved : "canceled teleport dismounted the traveler";
        mounted.veto = false;
        assert FadeTeleportMovement.teleport(mounted, target);
        assert mounted.moved && mount.moved && mounted.vehicle == mount;
    }
}
