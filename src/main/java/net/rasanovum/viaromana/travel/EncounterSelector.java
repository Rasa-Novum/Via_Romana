package net.rasanovum.viaromana.travel;

import java.util.Comparator;
import java.util.List;
import java.util.function.DoubleSupplier;
import net.rasanovum.nexus.PackedPosition;
import net.rasanovum.viaromana.api.travel.EncounterApi.EncounterContext;
import net.rasanovum.viaromana.api.travel.EncounterApi.TravelEncounter;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelContext;
import net.rasanovum.viaromana.path.Node;

/** Weight by route distance so denser node spacing cannot increase encounter odds. */
public final class EncounterSelector {
    private EncounterSelector() {}

    public record Stop(TravelEncounter encounter, Node node) {
        boolean isOnRoute(List<Node> nodes) {
            double clearance = encounter.clearance();
            if (!Double.isFinite(clearance) || clearance < 0) return false;
            double[] distances = routeDistances(nodes);
            for (int i = 1; i < nodes.size() - 1; i++) {
                if (nodes.get(i).getPos() == node.getPos()) {
                    return distances[i] >= clearance && distances[i] <= distances[nodes.size() - 1] - clearance;
                }
            }
            return false;
        }
    }

    private static double[] routeDistances(List<Node> nodes) {
        double[] distances = new double[nodes.size()];
        for (int i = 1; i < nodes.size(); i++) {
            distances[i] = distances[i - 1]
                    + Math.sqrt(PackedPosition.distanceSquared(nodes.get(i - 1).getPos(), nodes.get(i).getPos()));
        }
        return distances;
    }

    public static Stop select(TravelContext travel, List<TravelEncounter> encounters, DoubleSupplier random) {
        List<Node> nodes = travel.route().nodes();
        if (nodes.size() < 3 || encounters.isEmpty()) return null;
        double[] distances = routeDistances(nodes);
        double total = distances[distances.length - 1];
        Stop selected = null;
        double firstDistance = Double.POSITIVE_INFINITY;
        List<TravelEncounter> ordered = encounters.stream()
                .sorted(Comparator.comparing(value -> value.id().toString()))
                .toList();
        for (TravelEncounter encounter : ordered) {
            double clearance = encounter.clearance();
            if (!Double.isFinite(clearance) || clearance < 0) {
                throw new IllegalArgumentException("Invalid encounter clearance: " + encounter.id());
            }
            int first = 1;
            int last = nodes.size() - 2;
            while (first <= last && distances[first] < clearance) {
                first++;
            }
            while (last >= first && distances[last] > total - clearance) {
                last--;
            }
            // Assign each candidate the eligible stretch closest to it.
            double threshold = -Math.log1p(-random.getAsDouble());
            for (int index = first; index <= last; index++) {
                double start = index == first ? clearance : (distances[index - 1] + distances[index]) / 2;
                double end = index == last ? total - clearance : (distances[index] + distances[index + 1]) / 2;
                double span = end - start;
                if (span <= 0) {
                    continue;
                }
                double chance = encounter.chancePer100Blocks(new EncounterContext(travel, nodes.get(index)));
                if (!Double.isFinite(chance) || chance < 0 || chance > 1) {
                    throw new IllegalArgumentException("Invalid encounter chance: " + encounter.id());
                }
                if (chance == 0) {
                    continue;
                }
                double rate = -Math.log1p(-chance) / 100;
                if (threshold < rate * span || chance == 1) {
                    double occurrence = start + threshold / rate;
                    if (occurrence < firstDistance) {
                        firstDistance = occurrence;
                        selected = new Stop(encounter, nodes.get(index));
                    }
                    break;
                }
                threshold -= rate * span;
            }
        }
        return selected;
    }
}
