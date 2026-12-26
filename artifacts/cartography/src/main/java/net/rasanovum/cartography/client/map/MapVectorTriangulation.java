package net.rasanovum.cartography.client.map;

import java.util.ArrayList;
import java.util.List;
import net.rasanovum.cartography.client.map.MapVectorPath.Point;

/** Only simple polygons are supported. Holes and self-intersections are undefined. */
public final class MapVectorTriangulation {
    public record Triangle(Point a, Point b, Point c) {}

    private MapVectorTriangulation() {}

    public static List<Triangle> triangulate(List<Point> polygon) {
        List<Point> vertices = new ArrayList<>(polygon);
        for (int i = vertices.size() - 1; i >= 0 && vertices.size() >= 3; i--) {
            int n = vertices.size();
            int index = i % n;
            Point a = vertices.get((index + n - 1) % n);
            Point b = vertices.get(index);
            Point c = vertices.get((index + 1) % n);
            if (b.distance(a) <= 1e-8 || MapVectorPath.chordDistance(b, a, c) <= 1e-8) vertices.remove(index);
        }
        int n = vertices.size();
        if (n < 3) return List.of();
        double area = 0;
        for (int i = 1; i < n - 1; i++) area += cross(vertices.get(0), vertices.get(i), vertices.get(i + 1));
        if (area == 0) return List.of();
        double sign = Math.signum(area);
        boolean convex = true;
        for (int i = 0; i < n; i++) {
            if (sign * cross(vertices.get(i), vertices.get((i + 1) % n), vertices.get((i + 2) % n)) < 0) {
                convex = false;
                break;
            }
        }
        List<Triangle> triangles = new ArrayList<>(n - 2);
        if (convex) {
            for (int i = 1; i < n - 1; i++) triangles.add(new Triangle(vertices.get(0), vertices.get(i), vertices.get(i + 1)));
            return triangles;
        }
        while (vertices.size() > 3) {
            boolean clipped = false;
            for (int i = 0; i < vertices.size(); i++) {
                n = vertices.size();
                Point a = vertices.get((i + n - 1) % n);
                Point b = vertices.get(i);
                Point c = vertices.get((i + 1) % n);
                if (sign * cross(a, b, c) <= 0) continue;
                boolean occupied = false;
                for (Point p : vertices) {
                    if (p == a || p == b || p == c) continue;
                    if (sign * cross(a, b, p) >= 0 && sign * cross(b, c, p) >= 0 && sign * cross(c, a, p) >= 0) {
                        occupied = true;
                        break;
                    }
                }
                if (occupied) continue;
                triangles.add(new Triangle(a, b, c));
                vertices.remove(i);
                clipped = true;
                break;
            }
            if (!clipped) return List.of();
        }
        triangles.add(new Triangle(vertices.get(0), vertices.get(1), vertices.get(2)));
        return triangles;
    }

    private static double cross(Point a, Point b, Point c) {
        return (b.x() - a.x()) * (c.y() - a.y()) - (b.y() - a.y()) * (c.x() - a.x());
    }
}
