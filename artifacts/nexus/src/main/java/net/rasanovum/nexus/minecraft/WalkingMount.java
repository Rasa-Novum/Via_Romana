package net.rasanovum.nexus.minecraft;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
//? if >=1.21.5 {
/*import net.minecraft.world.entity.Mob;
*///?} else {
import net.minecraft.world.entity.Saddleable;
//?}
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

//? if >=26.2 {
/*import static net.minecraft.world.entity.EntityTypes.*;
*///?} else {
import static net.minecraft.world.entity.EntityType.*;
//?}

public final class WalkingMount {
    private WalkingMount() {}

    static boolean usesTurnInputs(Entity mount) {
        return mount != null && !(mount instanceof LivingEntity);
    }

    static boolean requiresLookSteering(Entity mount) {
        return steeringItem(mount) != null;
    }

    private static Item steeringItem(Entity mount) {
        if (mount == null) return null;
        if (mount.getType() == PIG) return Items.CARROT_ON_A_STICK;
        if (mount.getType() == STRIDER) return Items.WARPED_FUNGUS_ON_A_STICK;
        return null;
    }

    public static boolean canSteer(Player player) {
        Entity mount = player.getVehicle();
        if (mount == null) return true;
        //? if <1.20.1 {
        /*if (mount instanceof Saddleable saddleable && !saddleable.isSaddled()) return false;
        *///?}
        Item item = steeringItem(mount);
        if (item == null) return mount.getControllingPassenger() == player;
        // The controlling passenger may be null until the client selects the item.
        //? if >=1.21.5 {
        /*boolean saddled = mount instanceof Mob mob && mob.isSaddled();
        *///?} else {
        boolean saddled = mount instanceof Saddleable saddle && saddle.isSaddled();
        //?}
        return saddled && mount.getFirstPassenger() == player
                && (player.isHolding(item) || findSlot(player.getInventory(), item, true) >= 0);
    }

    static int equip(Player player) {
        Item item = steeringItem(player.getVehicle());
        if (item == null || player.isHolding(item)) return -1;
        Inventory inventory = player.getInventory();
        int slot = findSlot(inventory, item, true);
        if (slot < 0) return -1;
        //? if >=1.21.5 {
        /*int previous = inventory.getSelectedSlot();
        *///?} else {
        int previous = inventory.selected;
        //?}
        select(inventory, slot);
        return previous;
    }

    static void unequip(Player player, Entity mount, int previous) {
        if (previous < 0) return;
        Item item = steeringItem(mount);
        if (item == null || !player.getMainHandItem().is(item)) return;
        Inventory inventory = player.getInventory();
        if (inventory.getItem(previous).is(item)) previous = findSlot(inventory, item, false);
        if (previous >= 0) select(inventory, previous);
    }

    private static int findSlot(Inventory inventory, Item item, boolean matching) {
        for (int slot = 0; slot < 9; slot++) {
            if (inventory.getItem(slot).is(item) == matching) return slot;
        }
        return -1;
    }

    private static void select(Inventory inventory, int slot) {
        //? if >=1.21.5 {
        /*inventory.setSelectedSlot(slot);
        *///?} else {
        inventory.selected = slot;
        //?}
    }
}
