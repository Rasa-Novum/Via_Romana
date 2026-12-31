package net.rasanovum.cartography.client.map;

/** Use straight ARGB and GUI pixels unless the width scales with the world. */
public record MapVectorStyle(Stroke stroke, int fillArgb, boolean pixelated) {
    public MapVectorStyle(Stroke stroke, int fillArgb) {
        this(stroke, fillArgb, true);
    }

    public MapVectorStyle withPixelated(boolean pixelated) {
        return new MapVectorStyle(stroke, fillArgb, pixelated);
    }
    public record Width(double blocks, double minPx, double maxPx) {
        public Width {
            if (!Double.isFinite(blocks) || !Double.isFinite(minPx) || !Double.isFinite(maxPx)
                    || blocks < 0 || minPx <= 0 || maxPx < minPx)
                throw new IllegalArgumentException("Invalid width");
        }

        public static Width fixed(double px) { return new Width(0, px, px); }

        public static Width worldScaled(double blocks, double minPx, double maxPx) {
            return new Width(blocks, minPx, maxPx);
        }

        public double resolve(double worldScale) {
            return Math.max(minPx, Math.min(maxPx, blocks * worldScale));
        }
    }

    public enum Mode {
        SOLID, DASHED, RAIL
    }

    /** Duty gives the dash fraction or the ratio of tie width to spacing. */
    public record Pattern(Mode mode, double periodPx, double duty) {
        public Pattern {
            if (mode == null || !Double.isFinite(periodPx) || periodPx <= 0
                    || !Double.isFinite(duty) || duty <= 0 || duty > 1)
                throw new IllegalArgumentException("Invalid pattern");
        }

        public static Pattern solid() { return new Pattern(Mode.SOLID, 1, 1); }
        public static Pattern dashed(double periodPx, double duty) { return new Pattern(Mode.DASHED, periodPx, duty); }
        public static Pattern rail(double spacingPx, double tieWidthPx) {
            return new Pattern(Mode.RAIL, spacingPx, tieWidthPx / spacingPx);
        }

        public double period(double length, boolean closed) {
            return closed && length > 0 ? length / Math.max(1, Math.round(length / periodPx)) : periodPx;
        }
    }

    public record Stroke(int argb, Width width, Pattern pattern) {
        public Stroke {
            if (width == null || pattern == null) throw new IllegalArgumentException("Missing stroke style");
        }
    }
}
