package net.rasanovum.viaromana.api.travel;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelContext;
import net.rasanovum.viaromana.path.Node;
import org.jetbrains.annotations.Nullable;

public final class EncounterApi {
    private EncounterApi() {}

    public record EncounterContext(TravelContext travel, Node node) {}

    public interface TravelEncounter {
        ResourceLocation id();

        double chancePer100Blocks(EncounterContext context);

        /** Exclude this many blocks at each end of the route. */
        default double clearance() {
            return 32;
        }

        /** Measure from the player's position when the encounter becomes ready to resume. */
        default double resumeRadius() {
            return 16;
        }

        /** Start only after the player lands at the stop. */
        ActiveEncounter start(EncounterContext context);
    }

    public interface ActiveEncounter {
        /** The first true result stops polling and fixes the departure centre. */
        boolean canContinue();

        /** Return null to suppress the one-time continuation message. */
        @Nullable
        default Component continuationMessage() {
            return Component.translatable("message.via_romana.journey_ready");
        }

        /** Release encounter resources on both continuation and cancellation. */
        default void close() {}
    }
}
