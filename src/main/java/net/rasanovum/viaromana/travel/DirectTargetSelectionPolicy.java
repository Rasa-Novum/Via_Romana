package net.rasanovum.viaromana.travel;

import java.util.Optional;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationRequestContext;
import net.rasanovum.viaromana.api.travel.DestinationApi.DestinationSelectionPolicy;
import net.rasanovum.viaromana.path.Node;

public final class DirectTargetSelectionPolicy implements DestinationSelectionPolicy {
    @Override
    public Optional<Node> selectDestination(DestinationRequestContext context) {
        return context.graph()
                .getDestination(context.sourceNode().getPos())
                .map(meta -> meta.settings().directTarget())
                .flatMap(position -> context.graph().node(position.asLong()))
                .filter(target -> context.destinations().stream()
                        .anyMatch(destination -> destination.destinationNode().getPos() == target.getPos()));
    }
}
