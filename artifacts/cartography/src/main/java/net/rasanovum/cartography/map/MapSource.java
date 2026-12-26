package net.rasanovum.cartography.map;

import java.util.Objects;
import java.util.function.ToLongFunction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** Application-owned region authorization, evaluated on the server thread. */
@FunctionalInterface
public interface MapSource {
    @FunctionalInterface
    interface RegionPolicy {
        boolean canView(ServerLevel level, ServerPlayer player, int regionX, int regionZ);
    }

    boolean canViewRegion(ServerLevel level, ServerPlayer player, int regionX, int regionZ);

    /** Return a monotonic revision covering all players, or -1 to recheck every time. */
    default long authorizationRevision(ServerLevel level) {
        return -1L;
    }

    static MapSource allPrepared() {
        return regions((level, player, regionX, regionZ) -> true, level -> 0L);
    }

    static MapSource regions(RegionPolicy policy) {
        return regions(policy, level -> -1L);
    }

    static MapSource regions(RegionPolicy policy, ToLongFunction<ServerLevel> revision) {
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(revision, "revision");
        return new MapSource() {
            @Override
            public boolean canViewRegion(ServerLevel level, ServerPlayer player, int regionX, int regionZ) {
                return policy.canView(level, player, regionX, regionZ);
            }

            @Override
            public long authorizationRevision(ServerLevel level) {
                return revision.applyAsLong(level);
            }
        };
    }
}
