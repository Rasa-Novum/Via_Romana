package net.rasanovum.viaromana.travel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.rasanovum.viaromana.addons.builtin.transport.autowalk.AutoWalkTransportExecutor;
import net.rasanovum.viaromana.addons.builtin.transport.fadeteleport.FadeTeleportExecutor;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationFilter;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationPresentationProvider;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationSelectionPolicy;
import net.rasanovum.viaromana.api.travel.EncounterApi.TravelEncounter;
import net.rasanovum.viaromana.api.travel.TravelApi.CompanionProvider;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelContext;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelExecutor;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelRule;
import net.rasanovum.viaromana.path.KeyedRegistry;
import net.rasanovum.viaromana.travel.cost.TravelCostDestinationPresentationProvider;

public final class TravelRegistry {
    private static final List<DestinationSelectionPolicy> DESTINATION_SELECTION_POLICIES = new ArrayList<>();
    private static final List<DestinationFilter> DESTINATION_FILTERS = new ArrayList<>();
    private static final KeyedRegistry<DestinationPresentationProvider> DESTINATION_PRESENTATION_PROVIDERS = new KeyedRegistry<>(
            "destination presentation provider", DestinationPresentationProvider::id);
    private static final KeyedRegistry<TravelExecutor> EXECUTORS_BY_ID = new KeyedRegistry<>("travel executor", TravelExecutor::id);
    private static volatile List<TravelExecutor> sortedExecutors = List.of();
    private static final List<CompanionProvider> COMPANION_PROVIDERS = new ArrayList<>();
    private static final List<TravelRule> RULES = new ArrayList<>();
    private static final KeyedRegistry<TravelEncounter> ENCOUNTERS = new KeyedRegistry<>("encounter:", TravelEncounter::id);
    private static boolean initialized;

    private TravelRegistry() {}

    public static void initBuiltIns() {
        if (initialized) return;
        initialized = true;

        registerDestinationSelectionPolicy(new DirectTargetSelectionPolicy());
        registerDestinationPresentationProvider(new TravelCostDestinationPresentationProvider());
        registerExecutor(new AutoWalkTransportExecutor());
        registerExecutor(new FadeTeleportExecutor());
        registerCompanionProvider(CompanionEntities::collectLeashedMobs);
        registerCompanionProvider(CompanionEntities::collectPulledCart);
        registerCompanionProvider(CompanionEntities::collectLinkedEntities);
    }

    /** Only the built-in policies, fare preview and executors have client equivalents. */
    public static boolean supportsLocalPicker() {
        return DESTINATION_FILTERS.isEmpty()
                && DESTINATION_SELECTION_POLICIES.stream().allMatch(DirectTargetSelectionPolicy.class::isInstance)
                && DESTINATION_PRESENTATION_PROVIDERS.values().stream()
                        .allMatch(TravelCostDestinationPresentationProvider.class::isInstance)
                && sortedExecutors.stream().allMatch(executor -> executor instanceof AutoWalkTransportExecutor
                        || executor instanceof FadeTeleportExecutor);
    }

    public static void registerEncounter(TravelEncounter encounter) {
        ENCOUNTERS.register(encounter);
    }

    public static List<TravelEncounter> encounters() {
        return ENCOUNTERS.snapshot();
    }

    public static void registerDestinationSelectionPolicy(DestinationSelectionPolicy policy) {
        DESTINATION_SELECTION_POLICIES.add(policy);
    }

    public static void registerDestinationFilter(DestinationFilter filter) {
        DESTINATION_FILTERS.add(filter);
    }

    public static void registerDestinationPresentationProvider(DestinationPresentationProvider provider) {
        DESTINATION_PRESENTATION_PROVIDERS.replace(provider);
    }

    public static synchronized void registerExecutor(TravelExecutor executor) {
        EXECUTORS_BY_ID.replace(executor);
        sortedExecutors = EXECUTORS_BY_ID.ordered(Comparator.comparingInt(TravelExecutor::priority).reversed());
    }

    public static void registerRule(TravelRule rule) {
        RULES.add(rule);
    }

    public static List<DestinationSelectionPolicy> destinationSelectionPolicies() {
        return List.copyOf(DESTINATION_SELECTION_POLICIES);
    }

    public static List<DestinationFilter> destinationFilters() {
        return List.copyOf(DESTINATION_FILTERS);
    }

    public static List<DestinationPresentationProvider> destinationPresentationProviders() {
        return DESTINATION_PRESENTATION_PROVIDERS.snapshot();
    }

    public static Optional<TravelExecutor> selectExecutor(TravelContext context) {
        return selectExecutor(context, false);
    }

    static Optional<TravelExecutor> selectExecutor(TravelContext context, boolean autoWalkRequested) {
        if (!TravelService.canImmersiveTravel()) return Optional.empty();
        boolean walk = TravelService.usesAutoWalk(autoWalkRequested);
        for (TravelExecutor executor : sortedExecutors) {
            if (walk != AutoWalkTransportExecutor.ID.equals(executor.id())) continue;
            if (executor.canExecute(context)) return Optional.of(executor);
        }
        return Optional.empty();
    }

    public static void registerCompanionProvider(CompanionProvider provider) {
        COMPANION_PROVIDERS.add(provider);
    }

    public static List<CompanionProvider> companionProviders() {
        return List.copyOf(COMPANION_PROVIDERS);
    }

    public static List<TravelRule> rules() {
        return List.copyOf(RULES);
    }
}
