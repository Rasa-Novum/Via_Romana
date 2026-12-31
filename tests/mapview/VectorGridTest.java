package net.rasanovum.cartography.client.gui;

public final class VectorGridTest {
    private VectorGridTest() {}

    public static void verify() {
        int clipX = 262;
        int clipY = 10;
        int clipW = 128;
        int clipH = 128;

        var screen = MapVectorRenderer.PixelGrid.of(clipX, clipY, clipW, clipH, 123.45, -67.89, false);
        require(screen.width() == clipW && screen.height() == clipH, "Screen grid must match clip dimensions");
        require(screen.shiftX() == -clipX && screen.shiftY() == -clipY, "Screen grid must anchor to clip origin");
        near(screen.u0(), 0.0, 1e-6);
        near(screen.u1(), 1.0, 1e-6);
        near(screen.vBottom(), 0.0, 1e-6);
        near(screen.vTop(), 1.0, 1e-6);

        double scale = 1.25;
        double worldX = 100_000.5;
        double worldZ = -48_123.25;
        var base = MapVectorRenderer.PixelGrid.of(clipX, clipY, clipW, clipH, -124_674.125, 60_228.375, true);
        require(base.width() == clipW + 1 && base.height() == clipH + 1, "World grid needs 1px overscan");

        double[] deltas = { 0.0, 0.01, 0.37, 0.999, 1.25, -0.45, -42.73, 513.8125 };
        for (double dx : deltas) {
            for (double dz : deltas) {
                double originX = -124_674.125 + dx;
                double originY = 60_228.375 + dz;
                var grid = MapVectorRenderer.PixelGrid.of(clipX, clipY, clipW, clipH, originX, originY, true);
                double shiftDeltaX = grid.shiftX() - base.shiftX();
                double shiftDeltaY = grid.shiftY() - base.shiftY();
                near(shiftDeltaX, Math.rint(shiftDeltaX), 1e-12);
                near(shiftDeltaY, Math.rint(shiftDeltaY), 1e-12);

                double sx = worldX * scale + originX;
                double sy = worldZ * scale + originY;
                double u = grid.u0() + (sx - clipX) / clipW * (grid.u1() - grid.u0());
                double v = grid.vTop() + (sy - clipY) / clipH * (grid.vBottom() - grid.vTop());
                double sampledX = u * grid.width();
                double sampledY = (1.0 - v) * grid.height();
                near(sampledX, worldX * scale + grid.shiftX(), 1e-3);
                near(sampledY, worldZ * scale + grid.shiftY(), 1e-3);
            }
        }
    }

    private static void near(double actual, double expected, double tolerance) {
        require(Math.abs(actual - expected) <= tolerance, "Expected " + expected + " but got " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
