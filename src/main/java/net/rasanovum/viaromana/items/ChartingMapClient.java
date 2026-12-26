package net.rasanovum.viaromana.items;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.addons.builtin.pathedit.BuiltInPathEditActions;
import net.rasanovum.viaromana.client.core.ChartingHandler;
import net.rasanovum.viaromana.client.data.ClientGraphContext;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
final class ChartingMapClient {
    private static final ResourceLocation CHARTING = RegistryCompat.getLocation("minecraft:item.book.page_turn");
    private static final ResourceLocation SEVER = RegistryCompat.getLocation("minecraft:entity.sheep.shear");

    private ChartingMapClient() {}

    static void use(Player player) {
        if (!(player instanceof LocalPlayer localPlayer) || !(player.level() instanceof ClientLevel level)) {
            return;
        }

        var charting = ClientGraphContext.getInstance().getCharting();
        if (charting.isPending()) return;
        SoundEvent clickSound = SoundEvent.createVariableRangeEvent(CHARTING);
        if (!charting.isActive()) {
            if (!player.isCrouching()) {
                ChartingHandler.start(level, localPlayer);
            } else {
                ChartingHandler.editPath(BuiltInPathEditActions.Operation.SEVER_NEAREST_NODE);
                clickSound = SoundEvent.createVariableRangeEvent(SEVER);
            }
        } else if (!player.isCrouching()) {
            ChartingHandler.finish(level, localPlayer);
        } else {
            ChartingHandler.cancel(level, localPlayer, true);
        }

        player.playSound(clickSound, 1.0F, 1.0F);
    }
}
