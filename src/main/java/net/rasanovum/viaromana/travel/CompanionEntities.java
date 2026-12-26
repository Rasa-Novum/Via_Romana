package net.rasanovum.viaromana.travel;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
//? if >=26.1 {
/*import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueOutput;
*///?}
import net.rasanovum.rosetta.loaders.Platform;
import net.rasanovum.rosetta.nbt.NbtCompat;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.viaromana.integration.carts.CartCompat;

final class CompanionEntities {
    record NbtLink(String modId, String entityPattern, String... path) {}

    private static final List<NbtLink> NBT_LINKS = List.of(
            //? if fabric {
            new NbtLink("tm_wagon", "minecraft:player", "tm_wagon:entity_data", "tm_wagon:pulling_cart")
            //?} else if neoforge {
            /*new NbtLink("trotting_wagons", "trotting_wagons:*", "leftHorse"),
            new NbtLink("trotting_wagons", "trotting_wagons:*", "rightHorse"),
            new NbtLink("tm_wagon", "minecraft:player", "NeoForgeData", "tm_wagon:pulling_cart")
            *///?} else if forge && >=1.20 {
            /*new NbtLink("trotting_wagons", "trotting_wagons:*", "leftHorse"),
            new NbtLink("trotting_wagons", "trotting_wagons:*", "rightHorse"),
            new NbtLink("tm_wagon", "minecraft:player", "ForgeData", "tm_wagon:pulling_cart")
            *///?}
    );

    private CompanionEntities() {}

    static void collectLeashedMobs(ServerPlayer traveler, Entity entity, Consumer<Entity> companions) {
        ServerLevel level = EntityCompat.getPlayerServerLevel(traveler);
        level.getEntitiesOfClass(Mob.class, entity.getBoundingBox().inflate(12.0D),
                mob -> mob.getLeashHolder() == entity).forEach(companions);
    }

    static void collectPulledCart(ServerPlayer traveler, Entity entity, Consumer<Entity> companions) {
        if (!CartCompat.isLoaded()) return;
        Entity cart = CartCompat.getPulledCart(entity);
        if (cart != null) companions.accept(cart);
    }

    static void collectLinkedEntities(ServerPlayer traveler, Entity entity, Consumer<Entity> companions) {
        collectLinkedEntities(traveler, entity, NBT_LINKS, companions);
    }

    static void collectLinkedEntities(
            ServerPlayer traveler, Entity entity, List<NbtLink> links, Consumer<Entity> companions) {
        String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        ServerLevel level = EntityCompat.getPlayerServerLevel(traveler);
        CompoundTag data = null;
        for (NbtLink link : links) {
            if (!Platform.INSTANCE.isModLoaded(link.modId()) || !EntityIdPattern.matches(entityId, link.entityPattern())) {
                continue;
            }
            if (data == null) data = saveEntity(level, entity);

            CompoundTag compound = data;
            for (int i = 0; i < link.path().length - 1; i++) {
                compound = NbtCompat.getCompound(compound, link.path()[i]);
            }
            UUID uuid = NbtCompat.getUUID(compound, link.path()[link.path().length - 1]);
            if (uuid == null) continue;
            Entity companion = level.getEntity(uuid);
            if (companion != null) companions.accept(companion);
        }
    }

    private static CompoundTag saveEntity(ServerLevel level, Entity entity) {
        //? if >=26.1 {
        /*TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        entity.saveWithoutId(output);
        return output.buildResult();
        *///?} else {
        return entity.saveWithoutId(new CompoundTag());
        //?}
    }
}
