# Three-zombie ambush

Register this [fade-teleport encounter](../travel/encounters.md) once during common initialization. [API index](../../api-and-addons.md)

```java
TravelRegistry.registerEncounter(new AmbushEncounter());
```

On non-Peaceful difficulty the example guarantees an ambush on routes longer than 32 blocks with an interior node at least 16 route blocks from each end. Lower `chancePer100Blocks` for normal play.

Defeat all three zombies, then move more than 16 blocks from where the encounter ended. The default continuation message marks the start of that radius. Cancellation discards surviving mobs.

## AmbushEncounter.java

```java
package example.encounter;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
//? if >=26.1 {
/*import net.minecraft.world.entity.EntitySpawnReason;
*///?}
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.travel.EncounterApi.ActiveEncounter;
import net.rasanovum.viaromana.api.travel.EncounterApi.EncounterContext;
import net.rasanovum.viaromana.api.travel.EncounterApi.TravelEncounter;

public final class AmbushEncounter implements TravelEncounter {
    @Override
    public ResourceLocation id() {
        return RegistryCompat.getLocation("example:ambush");
    }

    @Override
    public double clearance() {
        return 16;
    }

    @Override
    public double resumeRadius() {
        return 16;
    }

    @Override
    public double chancePer100Blocks(EncounterContext context) {
        return context.travel().level().getDifficulty() != Difficulty.PEACEFUL ? 1 : 0;
    }

    @Override
    public ActiveEncounter start(EncounterContext context) {
        var level = context.travel().level();
        List<Mob> mobs = new ArrayList<>();
        try {
            BlockPos center = context.travel().player().blockPosition();
            for (int i = 0; i < 3; i++) {
                //? if >=26.1 {
                /*Mob zombie = EntityType.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
                *///?} else {
                Mob zombie = EntityType.ZOMBIE.create(level);
                //?}
                if (zombie == null) {
                    throw new IllegalStateException("Unable to create test ambush mob");
                }
                boolean positioned = false;
                for (BlockPos candidate : BlockPos.betweenClosed(center.offset(-5, -2, -5), center.offset(5, 2, 5))) {
                    if (candidate.distSqr(center) < 9 || !level.getBlockState(candidate.below())
                            .isFaceSturdy(level, candidate.below(), Direction.UP)) {
                        continue;
                    }
                    zombie.setPos(candidate.getX() + 0.5, candidate.getY(), candidate.getZ() + 0.5);
                    if (level.noCollision(zombie) && !level.containsAnyLiquid(zombie.getBoundingBox())
                            && mobs.stream().noneMatch(other -> other.getBoundingBox().intersects(zombie.getBoundingBox()))) {
                        positioned = true;
                        break;
                    }
                }
                if (!positioned) {
                    throw new IllegalStateException("No room for three test ambush mobs");
                }
                zombie.setPersistenceRequired();
                zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                zombie.setTarget(context.travel().player());
                if (!level.addFreshEntity(zombie)) {
                    throw new IllegalStateException("Unable to spawn test ambush mob");
                }
                mobs.add(zombie);
            }
        } catch (RuntimeException error) {
            mobs.forEach(Mob::discard);
            throw error;
        }
        EntityCompat.displayClientMessage(context.travel().player(),
                Component.literal("Ambush! Defeat the three zombies to continue your journey"), true);
        return new ActiveEncounter() {
            @Override
            public boolean canContinue() {
                for (Mob mob : mobs) {
                    if (mob.getHealth() > 0) {
                        if (mob.isRemoved()) {
                            throw new IllegalStateException("Test ambush mob disappeared before dying");
                        }
                        return false;
                    }
                }
                return true;
            }

            @Override
            public void close() {
                for (Mob mob : mobs) {
                    if (mob.isAlive()) {
                        mob.discard();
                    }
                }
            }
        };
    }
}
```
