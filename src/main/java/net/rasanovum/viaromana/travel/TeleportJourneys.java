package net.rasanovum.viaromana.travel;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.world.phys.Vec3;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.addons.builtin.transport.fadeteleport.FadeTeleportMovement;
import net.rasanovum.viaromana.api.travel.EncounterApi.ActiveEncounter;
import net.rasanovum.viaromana.api.travel.EncounterApi.EncounterContext;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelCancelReason;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelContext;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelLifecycle;
import net.rasanovum.viaromana.network.packets.TeleportFadeS2C;
import net.rasanovum.viaromana.util.EffectUtils;

public final class TeleportJourneys {
    private static final Map<UUID, Journey> JOURNEYS = new HashMap<>();
    private static final int DEPARTURE_FADE_TICKS = 20;
    private static final int CONTINUATION_FADE_TICKS = 40;
    private static final int HOLD_TICKS = 10;
    private static final int FADE_DOWN_TICKS = 20;
    private static final int FOOTSTEP_INTERVAL = 7;

    private TeleportJourneys() {}

    public static void start(TravelContext context, TravelLifecycle lifecycle) {
        cancel(context.player(), TravelCancelReason.INTERRUPTED);
        EncounterSelector.Stop stop = EncounterSelector.select(
                context, TravelRegistry.encounters(), context.player().getRandom()::nextDouble);
        Journey journey = new Journey(context, lifecycle, stop);
        JOURNEYS.put(context.player().getUUID(), journey);
        journey.beginFade();
    }

    public static void cancel(ServerPlayer player, TravelCancelReason reason) {
        Journey journey = JOURNEYS.get(player.getUUID());
        if (journey != null) journey.cancel(reason);
    }

    /** Include the landing animation but exclude time spent at the encounter. */
    public static boolean isTeleporting(ServerPlayer player) {
        Journey journey = JOURNEYS.get(player.getUUID());
        return journey != null && !journey.fadeFinished();
    }

    public static void emitParticles(ServerPlayer player) {
        ServerLevel serverLevel = EntityCompat.getPlayerServerLevel(player);
        double fadeAmount = 10;
        double particleRadius = 4;
        ThreadLocalRandom random = ThreadLocalRandom.current();

        serverLevel.sendParticles(
                ParticleTypes.ENCHANT,
                player.getX() + (random.nextDouble() * 0.2 - 0.1) * particleRadius,
                player.getY() + fadeAmount * 0.15,
                player.getZ() + (random.nextDouble() * 0.2 - 0.1) * particleRadius,
                32,
                (random.nextDouble() * 0.2 - 0.1) * particleRadius,
                fadeAmount * 0.02,
                (random.nextDouble() * 0.2 - 0.1) * particleRadius,
                0.5);
    }

    public static void tick(ServerLevel level) {
        if (level != level.getServer().overworld()) return;
        for (Journey journey : List.copyOf(JOURNEYS.values())) {
            ServerPlayer player = journey.context.player();
            if (level.getServer().getPlayerList().getPlayer(player.getUUID()) != player) {
                journey.cancel(TravelCancelReason.PLAYER_DISCONNECTED);
            } else if (!player.isAlive()) {
                journey.cancel(TravelCancelReason.PLAYER_DIED);
            } else if (player.level() != journey.context.level()) {
                journey.cancel(TravelCancelReason.INTERRUPTED);
            } else {
                try {
                    journey.tick();
                } catch (RuntimeException error) {
                    ViaRomana.LOGGER.error("Teleport journey failed", error);
                    EntityCompat.displayClientMessage(player, Component.translatable("message.via_romana.journey_unavailable"), false);
                    journey.cancel(TravelCancelReason.EXECUTOR_FAILED);
                }
            }
        }
    }

    public static void clear() {
        List.copyOf(JOURNEYS.values()).forEach(journey -> journey.cancel(TravelCancelReason.INTERRUPTED));
    }

    private enum Stage {
        DEPARTING, ENCOUNTER, CONTINUING, ARRIVED, CLOSED
    }

    private static final class Journey {
        private final TravelContext context;
        private final TravelLifecycle lifecycle;
        private final EncounterSelector.Stop stop;
        private final double resumeRadius;
        private Stage stage = Stage.DEPARTING;
        private long teleportAt;
        private ActiveEncounter active;
        private Vec3 completionPosition;

        private Journey(TravelContext context, TravelLifecycle lifecycle, EncounterSelector.Stop stop) {
            this.context = context;
            this.lifecycle = lifecycle;
            this.stop = stop;
            resumeRadius = stop == null ? 0 : stop.encounter().resumeRadius();
            if (stop != null && (!Double.isFinite(resumeRadius) || resumeRadius <= 0)) {
                throw new IllegalArgumentException(
                        "Invalid encounter resume radius: " + stop.encounter().id());
            }
        }

        private long time() { return context.level().getServer().overworld().getGameTime(); }

        private boolean fadeFinished() { return time() >= teleportAt + HOLD_TICKS + FADE_DOWN_TICKS; }

        private void beginFade() {
            int fadeUpTicks = stage == Stage.CONTINUING ? CONTINUATION_FADE_TICKS : DEPARTURE_FADE_TICKS;
            teleportAt = time() + fadeUpTicks;
            RosettaNetwork.sendToPlayer(
                    new TeleportFadeS2C(fadeUpTicks, HOLD_TICKS, FADE_DOWN_TICKS, FOOTSTEP_INTERVAL), context.player());
        }

        private void tick() {
            switch (stage) {
                case DEPARTING, CONTINUING -> {
                    if (time() >= teleportAt) arrive();
                }
                case ENCOUNTER -> tickEncounter();
                case ARRIVED -> {
                    if (fadeFinished()) close();
                }
                case CLOSED -> {
                }
            }
        }

        private void arrive() {
            if (stage == Stage.DEPARTING && !TravelService.canDepart(context, stop)
                    || stage == Stage.CONTINUING && !TravelService.canResume(context, stop.node())) {
                cancelUnavailable();
                return;
            }
            boolean encounterStop = stage == Stage.DEPARTING && stop != null;
            if (!FadeTeleportMovement.teleport(context.player(), encounterStop ? stop.node() : context.targetNode())) {
                cancel(TravelCancelReason.EXECUTOR_FAILED);
                return;
            }
            if (stage == Stage.DEPARTING) lifecycle.commitPayment();
            EffectUtils.applyEffect(context.player(), "travellers_fatigue");
            if (encounterStop) {
                active = Objects.requireNonNull(stop.encounter().start(new EncounterContext(context, stop.node())));
                stage = Stage.ENCOUNTER;
            } else {
                stage = Stage.ARRIVED;
                lifecycle.complete();
            }
        }

        private void tickEncounter() {
            if (completionPosition == null) {
                if (active.canContinue()) {
                    completionPosition = context.player().position();
                    Component message = active.continuationMessage();
                    if (message != null) EntityCompat.displayClientMessage(context.player(), message, true);
                }
            } else if (context.player().position().distanceToSqr(completionPosition) > resumeRadius * resumeRadius) {
                if (!TravelService.canResume(context, stop.node())) {
                    cancelUnavailable();
                    return;
                }
                closeEncounter();
                stage = Stage.CONTINUING;
                beginFade();
            }
        }

        private void cancelUnavailable() {
            EntityCompat.displayClientMessage(context.player(),
                    Component.translatable("message.via_romana.journey_unavailable"), true);
            cancel(TravelCancelReason.INTERRUPTED);
        }

        private void cancel(TravelCancelReason reason) {
            if (stage == Stage.CLOSED) return;
            boolean arrived = stage == Stage.ARRIVED;
            close();
            try {
                closeEncounter();
            } catch (RuntimeException error) {
                ViaRomana.LOGGER.error("Encounter cleanup failed", error);
            }
            if (arrived) return;
            try {
                lifecycle.cancel(reason);
            } catch (RuntimeException error) {
                ViaRomana.LOGGER.error("Teleport cancellation failed for {}", context.player().getUUID(), error);
            }
        }

        private void close() {
            stage = Stage.CLOSED;
            JOURNEYS.remove(context.player().getUUID(), this);
        }

        private void closeEncounter() {
            ActiveEncounter encounter = active;
            active = null;
            if (encounter != null) encounter.close();
        }
    }
}
