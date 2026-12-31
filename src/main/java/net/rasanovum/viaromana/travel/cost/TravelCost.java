package net.rasanovum.viaromana.travel.cost;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.api.travel.RouteApi.RoutePlan;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelContext;

public record TravelCost(int levels) {
    public static TravelCost quote(TravelContext context) {
        if (context.executor() != null && context.executor().physicalTravel()) return new TravelCost(0);
        return quote(context.player(), context.route());
    }

    public static TravelCost quote(Player player, RoutePlan route) {
        if (!chargesPlayer(player)) return new TravelCost(0);
        int levels = (int) Math.ceil(route.distance() * ViaRomanaConfig.travel_cost / 100.0D);
        return new TravelCost(Math.max(ViaRomanaConfig.distance_cost_minimum_levels, levels));
    }

    static boolean chargesPlayer(Player player) {
        return ViaRomanaConfig.travel_cost > 0 && !player.isCreative() && !player.isSpectator();
    }

    /** A null result means the player cannot cover the quoted fare. */
    public Payment reserve(ServerPlayer player) {
        if (player.experienceLevel < levels) return null;
        player.giveExperienceLevels(-levels);
        return new Payment(player, levels);
    }

    /** Once committed, a fare stays paid even if the rest of the trip is cancelled. */
    public static final class Payment {
        private final ServerPlayer player;
        private final int levels;
        private boolean settled;

        private Payment(ServerPlayer player, int levels) {
            this.player = player;
            this.levels = levels;
        }

        public void complete() {
            settled = true;
        }

        public void cancel() {
            if (settled) return;
            settled = true;
            if (player.isAlive()) player.giveExperienceLevels(levels);
        }
    }
}
