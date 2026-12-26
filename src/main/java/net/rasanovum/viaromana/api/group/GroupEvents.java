package net.rasanovum.viaromana.api.group;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.viaromana.ViaRomana;
import org.jetbrains.annotations.Nullable;

public final class GroupEvents {
    public enum Action {
        CREATED, UPDATED, REPARENTED, DISSOLVED
    }

    public record Change(
            ServerLevel level,
            @Nullable ServerPlayer actor,
            Action action,
            @Nullable Group previous,
            @Nullable Group current) {}

    private static final List<Consumer<Change>> LISTENERS = new CopyOnWriteArrayList<>();

    public static void register(Consumer<Change> listener) {
        LISTENERS.add(Objects.requireNonNull(listener, "listener"));
    }

    public static void changed(Change change) {
        Objects.requireNonNull(change, "change");
        for (Consumer<Change> listener : LISTENERS) {
            try {
                listener.accept(change);
            } catch (RuntimeException exception) {
                ViaRomana.LOGGER.warn("GroupEvents listener failed for {}", change.action(), exception);
            }
        }
    }

    private GroupEvents() {}
}
