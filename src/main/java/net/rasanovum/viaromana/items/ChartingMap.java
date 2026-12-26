package net.rasanovum.viaromana.items;

import net.rasanovum.rosetta.util.EntityCompat;

import net.rasanovum.rosetta.network.RosettaNetwork;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
//? if >=26.1 {
/*import net.minecraft.world.InteractionResult;
*///?} else {
import net.minecraft.world.InteractionResultHolder;
//?}
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.ViaRomanaPermissions;
import net.rasanovum.viaromana.network.packets.OpenChartingScreenS2C;
import net.rasanovum.viaromana.travel.TravelService;

public class ChartingMap extends Item {
    
    public ChartingMap(Properties properties) {
        super(properties.stacksTo(1));
    }
    
    @Override
    //? if >=26.1 {
    /*public InteractionResult use(Level level, Player player, InteractionHand hand) {
    *///?} else {
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
    //?}
        ItemStack itemStack = player.getItemInHand(hand);

        if (EntityCompat.isItemOnCooldown(player, this, itemStack)) {
            //? if >=26.1 {
            /*return InteractionResult.PASS;
            *///?} else {
            return InteractionResultHolder.pass(itemStack);
            //?}
        }

        if (player instanceof ServerPlayer serverPlayer && !ViaRomanaConfig.no_gui_charting) {
            if (!player.isCrouching() || !ViaRomanaConfig.remote_map_access) {
                ViaRomanaPermissions.sync(serverPlayer);
                if (!ViaRomanaPermissions.has(serverPlayer, ViaRomanaPermissions.CHARTING)) {
                    EntityCompat.displayClientMessage(serverPlayer,
                            Component.translatable("message.via_romana.charting_permission_denied"), true);
                } else {
                    RosettaNetwork.sendToPlayer(new OpenChartingScreenS2C(), serverPlayer);
                }
            } else {
                TravelService.handleDestinationRequest(serverPlayer, null, false);
            }
        } else if (level.isClientSide() && ViaRomanaConfig.no_gui_charting) {
            ChartingMapClient.use(player);
        }

        //? if >=26.1 {
        /*return InteractionResult.SUCCESS;
        *///?} else {
        return InteractionResultHolder.sidedSuccess(itemStack, level.isClientSide());
        //?}
    }

    public boolean isFoil(ItemStack stack) {
        return false;
    }
}
