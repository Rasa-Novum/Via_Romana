package net.rasanovum.nexus;

import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

/** Always return false so the scan can still find a closer match. */
public final class NearestCandidate<T> implements Predicate<T> {
    @FunctionalInterface
    public interface TieBreak {
        boolean prefer(long position, long previous);
    }

    private final int x;
    private final int y;
    private final int z;
    private final ToLongFunction<T> position;
    private final Predicate<T> filter;
    private final TieBreak tieBreak;
    private double closest;
    private T best;
    private long bestPosition;

    public NearestCandidate(long origin, double radius, ToLongFunction<T> position, Predicate<T> filter, TieBreak tieBreak) {
        x = PackedPosition.x(origin);
        y = PackedPosition.y(origin);
        z = PackedPosition.z(origin);
        this.position = position;
        this.filter = filter;
        this.tieBreak = tieBreak;
        closest = validRadius(radius) ? radius * radius : -1;
    }

    public static boolean validRadius(double radius) { return Double.isFinite(radius) && radius >= 0; }

    @Override
    public boolean test(T candidate) {
        long packed = position.applyAsLong(candidate);
        double distance = PackedPosition.distanceSquared(x, y, z, packed);
        if (distance <= closest && filter.test(candidate)
                && (distance < closest || best == null || tieBreak.prefer(packed, bestPosition))) {
            closest = distance;
            best = candidate;
            bestPosition = packed;
        }
        return false;
    }

    public Optional<T> result() { return Optional.ofNullable(best); }
}
