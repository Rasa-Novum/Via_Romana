package net.rasanovum.viaromana.init;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.stats.StatFormatter;
import net.minecraft.stats.Stats;

public final class StatInit {
    public static final ResourceLocation DISTANCE_CHARTED = ContentInit.DISTANCE_CHARTED;
    public static final ResourceLocation DISTANCE_WALKED = ContentInit.DISTANCE_WALKED;

    private StatInit() {}

    public static void initialize() {
        Stats.CUSTOM.get(DISTANCE_CHARTED, StatFormatter.DISTANCE);
        Stats.CUSTOM.get(DISTANCE_WALKED, StatFormatter.DISTANCE);
    }
}
