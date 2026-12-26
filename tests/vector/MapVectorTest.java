package net.rasanovum.cartography.client.map;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.rasanovum.cartography.client.map.MapVectorPath.Point;

public final class MapVectorTest {
    public static void main(String[] args) {
        curves();
        styles();
        polygon(List.of(p(0, 0), p(8, 0), p(8, 6), p(0, 6)), 48);
        polygon(List.of(p(0, 0), p(4, 0), p(4, 1), p(1, 1), p(1, 4), p(0, 4)), 7);
        polygon(List.of(p(0, 0), p(5, 0), p(5, 5), p(4, 5), p(4, 1), p(1, 1), p(1, 5), p(0, 5)), 13);
        polygon(List.of(p(0, 0), p(2, 0), p(4, 0), p(4, 4), p(0, 4), p(0, 0)), 16);
        System.out.println("MapVectorTest passed");
    }

    private static Point p(double x, double y) { return new Point(x, y); }

    private static void curves() {
        var curve = MapVectorPath.builder().moveTo(0, 0).cubicTo(0, 10, 10, 10, 10, 0).build();
        check(curve.intersects(2, 9, 8, 11), "conservative control-point bounds");
        check(!curve.intersects(20, 20, 30, 30), "offscreen path rejection");
        var far = curve.flatten(0.1, 0.5);
        var near = curve.flatten(10, 0.5);
        check(near.samples().size() > far.samples().size(), "adaptive samples");
        check(curve.flatten(10, 0.5) == near, "same-scale cache");
        double distance = 0;
        for (int i = 1; i < near.samples().size(); i++) {
            var previous = near.samples().get(i - 1);
            var current = near.samples().get(i);
            distance += previous.point().distance(current.point());
            close(current.distance(), distance);
        }
        close(distance, near.length());
        for (int i = 0; i <= 1000; i++) {
            double t = i / 1000.0;
            Point actual = p(100 * (3 * t * t - 2 * t * t * t), 300 * t * (1 - t));
            double error = Double.POSITIVE_INFINITY;
            for (int j = 1; j < near.samples().size(); j++) {
                error = Math.min(error, MapVectorPath.chordDistance(actual, near.samples().get(j - 1).point(),
                        near.samples().get(j).point()));
            }
            check(error <= 0.5, "curve/chord error " + error);
        }
        var loop = MapVectorPath.polygon(List.of(p(0, 0), p(3, 0), p(3, 4))).flatten(1, 0.5);
        close(loop.length(), 12);
        check(loop.triangles().size() == 1 && loop.triangles() == loop.triangles(), "fill cache");
        check(loop.closed() && loop.samples().size() == 3, "closed contour");
        check(MapVectorPath.builder().moveTo(0, 0).quadraticTo(2, 3, 4, 0)
                .catmullRomTo(p(0, 0), p(8, 0), p(10, 3)).build().flatten(5, 0.5).samples().size() > 3, "spline helpers");
        var backtrack = MapVectorPath.builder().moveTo(0, 0).cubicTo(30, 0, -20, 0, 1, 0).build();
        check(backtrack.flatten(1, 0.5).length() > 1, "collinear reversal");
    }

    private static void styles() {
        var width = MapVectorStyle.Width.worldScaled(3, 2, 9);
        close(width.resolve(0.1), 2);
        close(width.resolve(2), 6);
        close(width.resolve(30), 9);
        close(MapVectorStyle.Width.fixed(3).resolve(900), 3);
        var dash = MapVectorStyle.Pattern.dashed(10, 0.6);
        close(dash.period(103, true), 10.3);
        close(dash.period(103, false), 10);
        close(dash.period(3, true), 3);
        close(MapVectorStyle.Pattern.rail(8, 2).duty(), 0.25);
        var defaultStyle = new MapVectorStyle(new MapVectorStyle.Stroke(0xFF112233, width, dash), 0x22112233);
        check(defaultStyle.pixelated(), "default style should be pixelated");
        check(!defaultStyle.withPixelated(false).pixelated(), "withPixelated(false)");
        check(defaultStyle.withPixelated(false).withPixelated(true).pixelated(), "withPixelated(true)");
    }

    private static void polygon(List<Point> polygon, double area) {
        for (int winding = 0; winding < 2; winding++) {
            List<Point> points = new ArrayList<>(polygon);
            if (winding == 1) Collections.reverse(points);
            var triangles = MapVectorTriangulation.triangulate(points);
            double total = 0;
            for (var triangle : triangles) {
                var a = triangle.a();
                var b = triangle.b();
                var c = triangle.c();
                double signed = ((b.x() - a.x()) * (c.y() - a.y()) - (b.y() - a.y()) * (c.x() - a.x())) / 2;
                check(winding == 0 ? signed > 0 : signed < 0, "triangle winding");
                total += Math.abs(signed);
            }
            close(total, area);
        }
    }

    private static void close(double actual, double expected) {
        check(Math.abs(actual - expected) < 1e-7, actual + " != " + expected);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
