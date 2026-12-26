import java.util.List;
import net.rasanovum.cartography.client.map.MapVectorPath.Point;
import net.rasanovum.viaromana.client.gui.RoundedHull;

final class RoundedHullTest {
    private static final double PAD = 14;

    static void run() {
        require(outline(List.of(), PAD).isEmpty(), "empty hull");
        Point center = new Point(5, 7);
        List<Point> circle = outline(List.of(center, center), PAD);
        require(circle.size() >= 24, "circle samples");
        for (Point point : circle) near(Math.hypot(point.x() - center.x(), point.y() - center.y()), PAD);

        Point a = new Point(0, 0);
        Point b = new Point(40, 0);
        List<Point> capsule = outline(List.of(b, a), PAD);
        require(capsule.equals(outline(List.of(b, new Point(20, 0), a, a), PAD)), "collinear extremes");
        checkOutline(List.of(a, b), capsule);
        List<Point> collinear = RoundedHull.convexHull(List.of(a, new Point(7, 21), new Point(14, 42)));
        require(collinear.equals(List.of(a, new Point(14, 42))), "diagonal collinear extremes");
        List<Point> transformed = collinear.stream()
                .map(point -> new Point(point.x() * 0.13 + 107.1, point.y() * 0.13 - 83.2))
                .toList();
        checkOutline(transformed, RoundedHull.expand(transformed, PAD));
        near(capsule.stream().mapToDouble(Point::x).min().orElseThrow(), -PAD);
        near(capsule.stream().mapToDouble(Point::x).max().orElseThrow(), 40 + PAD);

        List<Point> square = List.of(a, b, new Point(40, 40), new Point(0, 40));
        List<Point> squareWithInterior = List.of(a, b, new Point(40, 40), new Point(0, 40),
                new Point(5, 5), new Point(20, 0), a);
        require(RoundedHull.convexHull(squareWithInterior).equals(square), "square convex hull");
        checkOutline(square, outline(squareWithInterior, PAD));

        List<Point> polygon = List.of(new Point(-13, -2), new Point(15, -11), new Point(40, 9),
                new Point(11, 35), new Point(-8, 24));
        List<Point> withInterior = List.of(polygon.get(3), polygon.get(0), new Point(0, 0),
                polygon.get(4), polygon.get(1), polygon.get(2), new Point(10, 10));
        require(RoundedHull.convexHull(withInterior).equals(polygon), "general convex hull");
        checkOutline(polygon, outline(withInterior, PAD));
    }

    private static List<Point> outline(List<Point> points, double pad) {
        return RoundedHull.expand(RoundedHull.convexHull(points), pad);
    }

    private static void checkOutline(List<Point> hull, List<Point> outline) {
        require(outline.size() > hull.size(), "arc samples were not generated");
        for (int i = 0; i < outline.size(); i++) {
            Point a = outline.get(i);
            Point b = outline.get((i + 1) % outline.size());
            Point c = outline.get((i + 2) % outline.size());
            double cross = (b.x() - a.x()) * (c.y() - b.y()) - (b.y() - a.y()) * (c.x() - b.x());
            require(cross >= -1e-7, "outline must follow convex boundary without reversing");
            double distance = Double.POSITIVE_INFINITY;
            for (int j = 0; j < hull.size(); j++) {
                distance = Math.min(distance, distanceToSegment(a, hull.get(j), hull.get((j + 1) % hull.size())));
            }
            near(distance, PAD);
        }
    }

    private static double distanceToSegment(Point p, Point a, Point b) {
        double dx = b.x() - a.x();
        double dy = b.y() - a.y();
        double t = Math.max(0, Math.min(1, ((p.x() - a.x()) * dx + (p.y() - a.y()) * dy) / (dx * dx + dy * dy)));
        return Math.hypot(p.x() - a.x() - t * dx, p.y() - a.y() - t * dy);
    }

    private static void near(double actual, double expected) {
        require(Math.abs(actual - expected) < 1e-7, "expected " + expected + ", got " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
