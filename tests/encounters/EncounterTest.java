import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.addons.builtin.transport.fadeteleport.FadeTeleportMovement;
import net.rasanovum.viaromana.api.travel.EncounterApi.*;
import net.rasanovum.viaromana.api.travel.RouteApi.RoutePlan;
import net.rasanovum.viaromana.api.travel.TravelApi.*;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.travel.*;
import net.rasanovum.viaromana.travel.cost.TravelCost;
import net.rasanovum.viaromana.util.EffectUtils;

public final class EncounterTest {
    static final class Definition implements TravelEncounter {
        final String id;
        double chance = 1;
        double clearance;
        int living = 3;
        int starts;
        int closes;
        boolean customMessage;
        Component message;
        int messageCalls;

        Definition(String id) {
            this.id = id;
        }

        public ResourceLocation id() {
            return new ResourceLocation(id);
        }

        public double clearance() {
            return clearance;
        }

        public double chancePer100Blocks(EncounterContext context) {
            return chance;
        }

        public ActiveEncounter start(EncounterContext context) {
            starts++;
            return new ActiveEncounter() {
                public boolean canContinue() {
                    return living == 0;
                }

                public Component continuationMessage() {
                    messageCalls++;
                    return customMessage ? message : ActiveEncounter.super.continuationMessage();
                }

                public void close() {
                    closes++;
                }
            };
        }
    }

    static final class Lifecycle implements TravelLifecycle {
        int completed;
        int canceled;
        int paymentsCommitted;

        public void commitPayment() {
            paymentsCommitted++;
        }

        public void complete() {
            completed++;
        }

        public void cancel(TravelCancelReason reason) {
            canceled++;
        }
    }

    static final class Fixture {
        final MinecraftServer server = new MinecraftServer();
        final ServerPlayer player = new ServerPlayer(server.world);
        final Definition encounter = new Definition("test:ambush");
        final Lifecycle lifecycle = new Lifecycle();
        final TravelContext context;

        Fixture() {
            TeleportJourneys.clear();
            server.player = player;
            context = context(player, 0, 50, 100);
            TravelRegistry.values = List.of(encounter);
            TravelService.valid = true;
            RosettaNetwork.fades = 0;
            FadeTeleportMovement.moves = 0;
            FadeTeleportMovement.succeeds = true;
            EffectUtils.applications = 0;
        }

        void start() {
            TeleportJourneys.start(context, lifecycle);
        }

        void advance(int ticks) {
            server.world.time += ticks;
            TeleportJourneys.tick(server.world);
        }

        void land() {
            advance(RosettaNetwork.fadeTicks);
        }
    }

    static TravelContext context(ServerPlayer player, int... xs) {
        List<Node> nodes = Arrays.stream(xs).mapToObj(x -> new Node(new BlockPos(x, 0, 0))).toList();
        return new TravelContext(
                player,
                player == null ? null : player.level(),
                null,
                null,
                nodes.get(0),
                nodes.get(nodes.size() - 1),
                null,
                new RoutePlan(nodes),
                null);
    }

    static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        selection();
        ordinaryJourney();
        replacementAndFailure();
        continuation();
        completionAwayFromArrival();
        cancellation();
        costs();
        continuationMessages();
        System.out.println(
                "EncounterTest passed: ordinary and interrupted travel, fade timing/tails, replacement and failed movement, distance probability, sparse/dense routes, bounds, selection order, three kills, completion-centered radius, slow fade, single continuation, cancellation, invalid routes, XP reservation/refund");
    }

    static void ordinaryJourney() {
        Fixture f = new Fixture();
        TravelRegistry.values = List.of();
        f.start();
        check(TeleportJourneys.isTeleporting(f.player), "departure animation missing");
        f.advance(19);
        check(FadeTeleportMovement.moves == 0, "teleported before fade reached black");
        f.advance(1);
        check(
                f.lifecycle.completed == 1 && FadeTeleportMovement.moves == 1 && EffectUtils.applications == 1,
                "ordinary arrival incorrect");
        check(TeleportJourneys.isTeleporting(f.player), "animation tail missing");
        f.advance(29);
        check(TeleportJourneys.isTeleporting(f.player), "animation tail ended early");
        f.advance(1);
        check(!TeleportJourneys.isTeleporting(f.player), "animation tail leaked");
        TeleportJourneys.cancel(f.player, TravelCancelReason.INTERRUPTED);
        check(f.lifecycle.canceled == 0 && f.lifecycle.completed == 1, "completed journey canceled afterward");
    }

    static void replacementAndFailure() {
        Fixture f = new Fixture();
        f.start();
        f.land();
        f.encounter.living = 0;
        TeleportJourneys.tick(f.server.world);
        f.player.position = new Vec3(67, 0, 0);
        TeleportJourneys.tick(f.server.world);
        f.advance(39);
        check(FadeTeleportMovement.moves == 1, "slow fade arrived early");
        f.advance(1);
        check(f.lifecycle.completed == 1, "slow fade never arrived");
        Lifecycle replacement = new Lifecycle();
        TravelRegistry.values = List.of();
        TeleportJourneys.start(f.context, replacement);
        check(f.lifecycle.canceled == 0, "replacing completed animation tail canceled old journey");
        f.land();
        check(replacement.completed == 1, "replacement disappeared");

        f = new Fixture();
        f.start();
        replacement = new Lifecycle();
        TeleportJourneys.start(f.context, replacement);
        check(f.lifecycle.canceled == 1, "replacement did not cancel pending journey");
        FadeTeleportMovement.succeeds = false;
        f.land();
        f.advance(100);
        check(replacement.canceled == 1 && replacement.completed == 0, "failed movement did not cancel once");
        check(
                f.encounter.starts == 0 && EffectUtils.applications == 0,
                "failed movement started encounter or applied fatigue");
    }

    static void continuationMessages() {
        for (int mode = 0; mode < 3; mode++) {
            Fixture f = new Fixture();
            f.encounter.customMessage = mode != 0;
            f.encounter.message = mode == 1 ? Component.translatable("test:leave_when_ready") : null;
            f.start();
            f.land();
            TeleportJourneys.tick(f.server.world);
            check(f.encounter.messageCalls == 0, "message requested before completion");
            f.encounter.living = 0;
            TeleportJourneys.tick(f.server.world);
            TeleportJourneys.tick(f.server.world);
            check(f.encounter.messageCalls == 1, "message not requested exactly once");
            if (mode == 2) {
                check(f.player.messages.isEmpty(), "null message was not suppressed");
            } else {
                check(
                        f.player.messages.equals(
                                List.of(mode == 0 ? "message.via_romana.journey_ready" : "test:leave_when_ready")),
                        "default/custom message not delivered");
            }
            f.player.position = new Vec3(67, 0, 0);
            TeleportJourneys.tick(f.server.world);
            check(RosettaNetwork.fades == 2, "message policy changed continuation");
            f.land();
        }
        Fixture peaceful = new Fixture();
        peaceful.encounter.living = 0;
        peaceful.start();
        peaceful.land();
        TeleportJourneys.tick(peaceful.server.world);
        check(peaceful.encounter.messageCalls == 1, "immediately available encounter did not announce continuation");
        peaceful.player.position = new Vec3(67, 0, 0);
        TeleportJourneys.tick(peaceful.server.world);
        check(RosettaNetwork.fades == 2, "peaceful encounter could not continue");
        peaceful.land();
    }

    static void selection() {
        Definition def = new Definition("test:a");
        def.chance = .1;
        TravelContext sparse = context(null, 0, 250, 500);
        TravelContext dense = context(null, 0, 50, 100, 150, 200, 250, 300, 350, 400, 450, 500);
        int hits = 0;
        for (int i = 0; i < 10000; i++) {
            double roll = (i + .5) / 10000;
            boolean a = EncounterSelector.select(sparse, List.of(def), () -> roll) != null;
            boolean b = EncounterSelector.select(dense, List.of(def), () -> roll) != null;
            check(a == b, "node density changed probability");
            if (a) hits++;
        }
        check(Math.abs(hits / 10000.0 - (1 - Math.pow(.9, 5))) < .0001, "wrong distance probability");
        def.chance = 1;
        def.clearance = 260;
        check(EncounterSelector.select(sparse, List.of(def), () -> .5) == null, "ignored endpoint bounds");
        check(
                EncounterSelector.select(context(null, 0, 500), List.of(def), () -> .5) == null,
                "selected destination as stop");
        def.clearance = 0;
        Definition later = new Definition("test:z");
        check(
                EncounterSelector.select(sparse, List.of(later, def), () -> .5).encounter() == def,
                "registration order won tie");
        def.chance = 0;
        check(EncounterSelector.select(sparse, List.of(def), () -> 0) == null, "zero chance fired");
        def.chance = Double.NaN;
        try {
            EncounterSelector.select(sparse, List.of(def), () -> .5);
            throw new AssertionError("invalid chance accepted");
        } catch (IllegalArgumentException expected) {
        }
    }

    static void continuation() {
        Fixture f = new Fixture();
        f.start();
        check(
                f.encounter.starts == 0 && EffectUtils.applications == 0,
                "event ran before arrival or intermediate fatigue");
        f.land();
        check(f.encounter.starts == 1 && f.lifecycle.completed == 0, "interruption completed journey");
        check(f.lifecycle.paymentsCommitted == 1 && EffectUtils.applications == 1,
                "arrival at encounter must commit fare and apply fatigue");
        for (int living = 3; living > 0; living--) {
            f.encounter.living = living;
            f.player.position = new Vec3(500, 0, 0);
            TeleportJourneys.tick(f.server.world);
            f.player.position = new Vec3(50, 0, 0);
            TeleportJourneys.tick(f.server.world);
            check(RosettaNetwork.fades == 1, "radius restricted movement during combat");
        }
        f.encounter.living = 0;
        TeleportJourneys.tick(f.server.world);
        TeleportJourneys.tick(f.server.world);
        check(
                Collections.frequency(f.player.messages, "message.via_romana.journey_ready") == 1,
                "ready notification repeated");
        check(RosettaNetwork.fades == 1, "completion teleported before leaving radius");
        f.player.position = new Vec3(67, .5, .5);
        TeleportJourneys.tick(f.server.world);
        TeleportJourneys.tick(f.server.world);
        check(f.encounter.closes == 1, "wrong destination or cleanup");
        check(EffectUtils.applications == 1 && RosettaNetwork.fades == 2, "wrong legs/fatigue");
        check(RosettaNetwork.fadeTicks == 40, "continuation did not use slower fade");
        f.land();
        check(
                EffectUtils.applications == 2 && FadeTeleportMovement.target == f.context.targetNode(),
                "final arrival/fatigue incorrect");
        check(f.lifecycle.completed == 1 && f.encounter.starts == 1, "completion repeated or encounter rerolled");
        TeleportJourneys.tick(f.server.world);
        check(RosettaNetwork.fades == 2, "stale continuation fired");
    }

    static void completionAwayFromArrival() {
        Fixture f = new Fixture();
        f.start();
        f.land();
        f.player.position = new Vec3(100, 0, 0);
        f.encounter.living = 0;
        TeleportJourneys.tick(f.server.world);
        TeleportJourneys.tick(f.server.world);
        check(RosettaNetwork.fades == 1, "finishing away from arrival teleported immediately");
        check(
                Collections.frequency(f.player.messages, "message.via_romana.journey_ready") == 1,
                "missing common completion message");
        f.player.position = new Vec3(110, 0, 0);
        TeleportJourneys.tick(f.server.world);
        check(RosettaNetwork.fades == 1, "completion center moved or radius ignored");
        f.player.position = new Vec3(116, 0, 0);
        TeleportJourneys.tick(f.server.world);
        check(RosettaNetwork.fades == 1, "exact boundary triggered early");
        f.player.position = new Vec3(117, 0, 0);
        TeleportJourneys.tick(f.server.world);
        check(RosettaNetwork.fades == 2, "leaving completion radius did not continue");
        f.land();
    }

    static void cancellation() {
        for (int scenario = 0; scenario < 7; scenario++) {
            Fixture f = new Fixture();
            f.start();
            if (scenario < 4 || scenario == 6) f.land();
            switch (scenario) {
                case 0 -> f.player.alive = false;
                case 1 -> f.server.player = null;
                case 2 -> f.player.world = new MinecraftServer().world;
                case 3 -> {
                    f.encounter.living = 0;
                    TravelService.valid = false;
                    TeleportJourneys.tick(f.server.world);
                    f.player.position = new Vec3(67, 0, 0);
                    TeleportJourneys.tick(f.server.world);
                    check(RosettaNetwork.fades == 1, "invalid route resumed");
                }
                case 4 -> TeleportJourneys.cancel(f.player, TravelCancelReason.INTERRUPTED);
                case 5 -> {
                    TravelService.valid = false;
                    f.land();
                    check(f.player.messages.equals(List.of("message.via_romana.journey_unavailable")),
                            "invalid departure did not notify player");
                    check(FadeTeleportMovement.moves == 0 && f.encounter.starts == 0, "invalid departure moved player");
                }
                case 6 -> {
                    f.encounter.living = 0;
                    TeleportJourneys.tick(f.server.world);
                    f.player.position = new Vec3(67, 0, 0);
                    TeleportJourneys.tick(f.server.world);
                    check(RosettaNetwork.fades == 2, "continuation fade did not start");
                    TravelService.valid = false;
                    f.land();
                    check(FadeTeleportMovement.moves == 1, "invalid continuation moved player");
                }
            }
            TeleportJourneys.tick(f.server.world);
            TeleportJourneys.cancel(f.player, TravelCancelReason.INTERRUPTED);
            check(f.lifecycle.canceled == 1 && f.lifecycle.completed == 0, "cancel not exactly once");
            int arrivals = scenario < 4 || scenario == 6 ? 1 : 0;
            check(f.encounter.closes == arrivals, "encounter leaked");
            check(f.lifecycle.paymentsCommitted == arrivals && EffectUtils.applications == arrivals,
                    "canceled journey settled the wrong number of landings");
            int moves = FadeTeleportMovement.moves;
            f.advance(100);
            check(
                    FadeTeleportMovement.moves == moves && !TeleportJourneys.isTeleporting(f.player),
                    "canceled movement survived");
        }
    }

    static void costs() {
        Fixture f = new Fixture();
        ViaRomanaConfig.travel_cost = 2;
        ViaRomanaConfig.distance_cost_minimum_levels = 1;
        RoutePlan route = new RoutePlan(List.of(
                new Node(new BlockPos(0, 0, 0)),
                new Node(new BlockPos(0, 0, 125)),
                new Node(new BlockPos(125, 0, 125))));
        TravelContext context = new TravelContext(
                f.player,
                f.server.world,
                f.context.graph(),
                null,
                f.context.sourceNode(),
                f.context.targetNode(),
                f.context.network(),
                route,
                null);
        TravelCost quote = TravelCost.quote(context);
        RoutePlan preview = RoutePlan.deferred(route.distance(), () -> {
            throw new AssertionError("preview should only read the distance");
        });
        check(TravelCost.quote(f.player, preview).equals(quote), "local fare differs from server quote");
        check(quote.levels() == 5, "fare must follow route, not straight-line distance");
        ViaRomanaConfig.travel_cost = 100;
        TravelCost.Payment paid = quote.reserve(f.player);
        check(paid != null && f.player.experienceLevel == 15, "quote changed before reservation");
        paid.complete();
        paid.cancel();
        check(f.player.experienceLevel == 15, "completed fare refunded");
        paid = quote.reserve(f.player);
        paid.cancel();
        paid.cancel();
        check(f.player.experienceLevel == 15, "refund was not exactly once");
        paid = quote.reserve(f.player);
        f.player.alive = false;
        paid.cancel();
        check(f.player.experienceLevel == 10, "death refunded fare");
        f.player.alive = true;
        f.player.experienceLevel = 4;
        check(quote.reserve(f.player) == null && f.player.experienceLevel == 4, "unaffordable fare charged");
        f.player.creative = true;
        check(TravelCost.quote(context).levels() == 0, "creative charged");
        f.player.creative = false;
        f.player.spectator = true;
        check(TravelCost.quote(context).levels() == 0, "spectator charged");
        f.player.spectator = false;
        TravelExecutor physical = new TravelExecutor() {
            public ResourceLocation id() {
                return new ResourceLocation("test:physical");
            }

            public boolean canExecute(TravelContext c) {
                return true;
            }

            public boolean physicalTravel() {
                return true;
            }

            public TravelStartResult start(TravelContext c, TravelLifecycle l) {
                return TravelStartResult.completed();
            }
        };
        check(TravelCost.quote(context.withExecutor(physical)).levels() == 0, "physical travel charged");
        ViaRomanaConfig.travel_cost = 1;
        check(TravelCost.quote(context).levels() == 3, "fare not rounded up");
        ViaRomanaConfig.distance_cost_minimum_levels = 8;
        check(TravelCost.quote(context).levels() == 8, "minimum ignored");
        ViaRomanaConfig.travel_cost = 0;
        check(TravelCost.quote(context).levels() == 0, "minimum enabled disabled costs");
    }
}
