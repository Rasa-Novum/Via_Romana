package net.rasanovum.cartography.client.map;

import java.util.ArrayList;
import java.util.List;

public final class MapVectorPath {
    public record Point(double x, double y) {
        public Point {
            if (!Double.isFinite(x) || !Double.isFinite(y)) throw new IllegalArgumentException("Non-finite point");
        }

        Point mix(Point other, double t) {
            return new Point(x + (other.x - x) * t, y + (other.y - y) * t);
        }

        double distance(Point other) {
            return Math.hypot(x - other.x, y - other.y);
        }

        Point scale(double scale) {
            return new Point(x * scale, y * scale);
        }
    }

    public record Sample(Point point, double distance) {}
    public static final class Flattened {
        private final List<Sample> samples;
        private final boolean closed;
        private final double length;
        private volatile List<MapVectorTriangulation.Triangle> triangles;

        private Flattened(List<Sample> samples, boolean closed, double length) {
            this.samples = List.copyOf(samples);
            this.closed = closed;
            this.length = length;
        }

        public List<Sample> samples() { return samples; }
        public boolean closed() { return closed; }
        public double length() { return length; }

        public List<MapVectorTriangulation.Triangle> triangles() {
            if (!closed) return List.of();
            var cached = triangles;
            if (cached == null) {
                cached = List.copyOf(MapVectorTriangulation.triangulate(samples.stream().map(Sample::point).toList()));
                triangles = cached;
            }
            return cached;
        }
    }

    private record Segment(Point firstControl, Point secondControl, Point end) {}
    private record Cache(double scale, double tolerance, Flattened path) {}

    private final Point start;
    private final List<Segment> segments;
    private final boolean closed;
    private final double minX;
    private final double minY;
    private final double maxX;
    private final double maxY;
    private volatile Cache cache;

    private MapVectorPath(Point start, List<Segment> segments, boolean closed) {
        this.start = start;
        this.segments = List.copyOf(segments);
        this.closed = closed;
        double x0 = start.x;
        double y0 = start.y;
        double x1 = start.x;
        double y1 = start.y;
        for (Segment segment : segments) {
            for (Point point : segment.firstControl == null
                    ? List.of(segment.end)
                    : List.of(segment.firstControl, segment.secondControl, segment.end)) {
                x0 = Math.min(x0, point.x);
                y0 = Math.min(y0, point.y);
                x1 = Math.max(x1, point.x);
                y1 = Math.max(y1, point.y);
            }
        }
        minX = x0;
        minY = y0;
        maxX = x1;
        maxY = y1;
    }

    /** Reject offscreen curves by their control bounds before subdivision. */
    public boolean intersects(double x0, double y0, double x1, double y1) {
        return maxX >= x0 && minX <= x1 && maxY >= y0 && minY <= y1;
    }

    public static Builder builder() { return new Builder(); }

    public static MapVectorPath polyline(List<Point> points) {
        return fromPoints(points).build();
    }

    public static MapVectorPath polygon(List<Point> points) {
        return fromPoints(points).close().build();
    }

    private static Builder fromPoints(List<Point> points) {
        Builder builder = builder();
        for (Point point : points) {
            if (builder.start == null) builder.moveTo(point.x, point.y);
            else builder.lineTo(point.x, point.y);
        }
        return builder;
    }

    public Flattened flatten(double tolerancePx) { return flatten(1, tolerancePx); }

    /** Exclude translation so panning reuses the flattened curve. */
    public Flattened flatten(double scale, double tolerancePx) {
        if (!(scale > 0) || !Double.isFinite(scale) || !(tolerancePx > 0) || !Double.isFinite(tolerancePx)) {
            throw new IllegalArgumentException("Invalid scale or tolerance");
        }
        Cache previous = cache;
        if (previous != null && previous.scale == scale && previous.tolerance == tolerancePx) return previous.path;
        List<Sample> samples = new ArrayList<>();
        Point current = start.scale(scale);
        append(samples, current);
        for (Segment segment : segments) {
            Point end = segment.end.scale(scale);
            if (segment.firstControl == null) append(samples, end);
            else
                subdivide(samples, current, segment.firstControl.scale(scale), segment.secondControl.scale(scale),
                        end, tolerancePx, 0);
            current = end;
        }
        if (closed && samples.size() > 1 && current.distance(samples.get(0).point) <= 1e-8) {
            samples.remove(samples.size() - 1);
        }
        Sample last = samples.get(samples.size() - 1);
        double length = last.distance + (closed ? last.point.distance(samples.get(0).point) : 0);
        Flattened result = new Flattened(samples, closed, length);
        cache = new Cache(scale, tolerancePx, result);
        return result;
    }

    private static void append(List<Sample> samples, Point point) {
        if (samples.isEmpty()) {
            samples.add(new Sample(point, 0));
            return;
        }
        Sample last = samples.get(samples.size() - 1);
        double length = last.point.distance(point);
        if (length > 1e-8) samples.add(new Sample(point, last.distance + length));
    }

    private static void subdivide(List<Sample> samples, Point a, Point b, Point c, Point d, double tolerance, int depth) {
        // Distance to the finite chord also catches collinear curves that double back.
        if (depth >= 20 || Math.max(chordDistance(b, a, d), chordDistance(c, a, d)) <= tolerance) {
            append(samples, d);
            return;
        }
        Point ab = a.mix(b, 0.5);
        Point bc = b.mix(c, 0.5);
        Point cd = c.mix(d, 0.5);
        Point abc = ab.mix(bc, 0.5);
        Point bcd = bc.mix(cd, 0.5);
        Point middle = abc.mix(bcd, 0.5);
        subdivide(samples, a, ab, abc, middle, tolerance, depth + 1);
        subdivide(samples, middle, bcd, cd, d, tolerance, depth + 1);
    }

    static double chordDistance(Point p, Point a, Point b) {
        double dx = b.x - a.x;
        double dy = b.y - a.y;
        double lengthSquared = dx * dx + dy * dy;
        if (lengthSquared == 0) return p.distance(a);
        double t = Math.max(0, Math.min(1, ((p.x - a.x) * dx + (p.y - a.y) * dy) / lengthSquared));
        return p.distance(a.mix(b, t));
    }

    public static final class Builder {
        private Point start;
        private Point current;
        private final List<Segment> segments = new ArrayList<>();
        private boolean closed;

        public Builder moveTo(double x, double y) {
            if (start != null) throw new IllegalStateException("Use a separate path for another contour");
            start = current = new Point(x, y);
            return this;
        }

        public Builder lineTo(double x, double y) {
            requireOpen();
            current = new Point(x, y);
            segments.add(new Segment(null, null, current));
            return this;
        }

        public Builder cubicTo(double cx1, double cy1, double cx2, double cy2, double x, double y) {
            requireOpen();
            current = new Point(x, y);
            segments.add(new Segment(new Point(cx1, cy1), new Point(cx2, cy2), current));
            return this;
        }

        public Builder quadraticTo(double cx, double cy, double x, double y) {
            requireOpen();
            Point control = new Point(cx, cy);
            Point end = new Point(x, y);
            Point first = current.mix(control, 2.0 / 3);
            Point second = end.mix(control, 2.0 / 3);
            return cubicTo(first.x, first.y, second.x, second.y, x, y);
        }

        public Builder catmullRomTo(Point previous, Point end, Point next) {
            requireOpen();
            return cubicTo(current.x + (end.x - previous.x) / 6, current.y + (end.y - previous.y) / 6,
                    end.x - (next.x - current.x) / 6, end.y - (next.y - current.y) / 6, end.x, end.y);
        }

        public Builder close() {
            requireOpen();
            closed = true;
            return this;
        }

        public MapVectorPath build() {
            if (start == null) throw new IllegalStateException("Empty path");
            return new MapVectorPath(start, segments, closed);
        }

        private void requireOpen() {
            if (start == null || closed) throw new IllegalStateException("Path must be open and have a start");
        }
    }
}
