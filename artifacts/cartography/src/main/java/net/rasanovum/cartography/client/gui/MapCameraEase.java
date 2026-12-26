package net.rasanovum.cartography.client.gui;

record MapCameraEase(MapCoordinateSystem start, MapCoordinateSystem target, long startNanos) {
    private static final long DURATION_NANOS = 160_000_000L;

    boolean complete(long now) {
        return now - startNanos >= DURATION_NANOS;
    }

    MapCoordinateSystem sample(long now, int width, int height, int margin, boolean cover) {
        float t = Math.max(0.0f, Math.min(1.0f, (now - startNanos) / (float) DURATION_NANOS));
        float remaining = 1.0f - t;
        float eased = 1.0f - remaining * remaining * remaining;
        return start.interpolate(target, eased).clamped(width, height, margin, cover);
    }
}
