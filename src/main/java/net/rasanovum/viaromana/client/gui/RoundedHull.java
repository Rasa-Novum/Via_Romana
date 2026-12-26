package net.rasanovum.viaromana.client.gui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.rasanovum.cartography.client.map.MapVectorPath.Point;

public final class RoundedHull {
    private static final double MAX_ARC_STEP = Math.PI / 12;

    public static List<Point> convexHull(List<Point> points) {
        List<Point> sorted = points.stream().distinct()
                .sorted(Comparator.comparingDouble(Point::x).thenComparingDouble(Point::y))
                .toList();
        if (sorted.size() < 2) return sorted;

        List<Point> lower = new ArrayList<>();
        List<Point> upper = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            appendHullPoint(lower, sorted.get(i));
            appendHullPoint(upper, sorted.get(sorted.size() - 1 - i));
        }
        lower.remove(lower.size() - 1);
        upper.remove(upper.size() - 1);
        lower.addAll(upper);
        return lower;
    }

    private static void appendHullPoint(List<Point> hull, Point point) {
        while (hull.size() >= 2 && cross(hull.get(hull.size() - 2), hull.get(hull.size() - 1), point) <= 0) {
            hull.remove(hull.size() - 1);
        }
        hull.add(point);
    }

    private static double cross(Point a, Point b, Point c) {
        return (b.x() - a.x()) * (c.y() - a.y()) - (b.y() - a.y()) * (c.x() - a.x());
    }

    public static List<Point> expand(List<Point> hull, double pad) {
        int count = hull.size();
        if (count == 0 || pad <= 0) return hull;

        List<Point> outline = new ArrayList<>();
        if (count == 1) {
            appendArc(outline, hull.get(0), pad, 0, 2 * Math.PI, false);
            return outline;
        }
        // Opposite normals at the two endpoints produce semicircular caps.
        for (int i = 0; i < count; i++) {
            Point vertex = hull.get(i);
            double start = outwardNormalAngle(hull.get((i + count - 1) % count), vertex);
            double end = outwardNormalAngle(vertex, hull.get((i + 1) % count));
            double sweep = (end - start + 2 * Math.PI) % (2 * Math.PI);
            appendArc(outline, vertex, pad, start, sweep, true);
        }
        return outline;
    }

    private static double outwardNormalAngle(Point from, Point to) {
        return Math.atan2(from.x() - to.x(), to.y() - from.y());
    }

    private static void appendArc(List<Point> points, Point center, double radius,
                                  double start, double sweep, boolean includeEnd) {
        int steps = Math.max(1, (int) Math.ceil(sweep / MAX_ARC_STEP));
        int samples = includeEnd ? steps + 1 : steps;
        for (int i = 0; i < samples; i++) {
            double angle = start + sweep * i / steps;
            points.add(new Point(center.x() + radius * Math.cos(angle), center.y() + radius * Math.sin(angle)));
        }
    }

    private RoundedHull() {}
}
