package net.rasanovum.viaromana.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.rasanovum.rosetta.util.RegistryCompat;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class FadeManager {
    private static int fadeUpTicks = 0;
    private static int holdTicks = 0;
    private static int fadeDownTicks = 0;
    private static int footstepInterval = 0;
    private static int currentTick = 0;
    private static boolean active = false;

    private FadeManager() {}

    public static void clear() {
        currentTick = 0;
        active = false;
    }

    public static boolean isActive() {
        return active;
    }

    public static void startFade(int fadeUp, int hold, int fadeDown, int footstep) {
        fadeUpTicks = fadeUp;
        holdTicks = hold;
        fadeDownTicks = fadeDown;
        footstepInterval = footstep;
        currentTick = 0;
        active = true;
    }

    public static void onClientTick() {
        if (!active) return;

        currentTick++;

        if (footstepInterval > 0 && currentTick % footstepInterval == 0) {
            playFootstep();
        }

        int totalTicks = fadeUpTicks + holdTicks + fadeDownTicks;
        if (currentTick >= totalTicks) {
            clear();
        }
    }

    public static float getCurrentFadeAlpha() {
        if (!active) return 0f;

        int tick = currentTick;

        if (tick < fadeUpTicks) return (float) tick / fadeUpTicks;

        tick -= fadeUpTicks;
        if (tick < holdTicks) return 1.0f;

        tick -= holdTicks;
        return tick < fadeDownTicks ? 1.0f - ((float) tick / fadeDownTicks) : 0f;
    }

    private static void playFootstep() {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        Level level = mc.level;

        if (player == null || level == null) return;

        BlockPos soundSource = player.getOnPos();
        BlockState blockState = level.getBlockState(soundSource);
        ResourceLocation soundId =
                BuiltInRegistries.SOUND_EVENT.getKey(blockState.getSoundType().getStepSound());

        if (soundId == null) {
            soundId = RegistryCompat.getLocation("minecraft:block.grass.step");
        }

        level.playLocalSound(
                soundSource.getX(),
                soundSource.getY(),
                soundSource.getZ(),
                RegistryCompat.registryGet(BuiltInRegistries.SOUND_EVENT, soundId),
                SoundSource.BLOCKS,
                0.2f,
                1.0f,
                false);
    }
}
