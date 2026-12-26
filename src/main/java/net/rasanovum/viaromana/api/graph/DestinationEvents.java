package net.rasanovum.viaromana.api.graph;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.path.DestinationMetadata;

/** Destruction has no player. A null current record indicates removal. */
public final class DestinationEvents {
    public record Change(
            ServerLevel level,
            ServerPlayer player,
            long node,
            DestinationMetadata previous,
            DestinationMetadata current) {}

    private static final List<Consumer<Change>> LISTENERS = new CopyOnWriteArrayList<>();

    public static void register(Consumer<Change> listener) {
        LISTENERS.add(Objects.requireNonNull(listener, "listener"));
    }

    public static void changed(Change change) {
        for (Consumer<Change> listener : LISTENERS) {
            try {
                listener.accept(change);
            } catch (RuntimeException exception) {
                ViaRomana.LOGGER.warn("DestinationEvents listener failed for node {}", change.node(), exception);
            }
        }
    }

    private DestinationEvents() {}
}
