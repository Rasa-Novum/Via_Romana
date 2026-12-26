package net.rasanovum.cartography.client.map;

import net.rasanovum.cartography.map.TerrainScale;

/** Shader colours use packed RGB. */
public record MapStyle(
        float opacity,
        float cloudDensity,
        int lineColor,
        float lineOpacity,
        float clearingDistance,
        boolean weather,
        float edgeGrain,
        float cloudRenderScale,
        float lodThreshold) {
    public static final float MIN_CLOUD_RENDER_SCALE = 0.25f;
    public static final float MAX_CLOUD_RENDER_SCALE = 1.0f;
    public static final float DEFAULT_CLOUD_RENDER_SCALE = 1.0f;
    public static final float DEFAULT_LOD_THRESHOLD = (float) TerrainScale.DEFAULT_TRANSITION;

    public static final MapStyle DEFAULT = new MapStyle(1, 0, 0xffffff, 1, 0, true, 0.0f);

    public MapStyle(float opacity, float cloudDensity, int lineColor, float lineOpacity,
                    float clearingDistance, boolean weather, float edgeGrain) {
        this(opacity, cloudDensity, lineColor, lineOpacity, clearingDistance, weather, edgeGrain,
                DEFAULT_CLOUD_RENDER_SCALE, DEFAULT_LOD_THRESHOLD);
    }

    public MapStyle {
        cloudDensity = sanitizeCloudDensity(cloudDensity);
        edgeGrain = Math.max(0.0f, Math.min(1.0f, Float.isFinite(edgeGrain) ? edgeGrain : 0.0f));
        cloudRenderScale = sanitizeCloudRenderScale(cloudRenderScale);
        lodThreshold = sanitizeLodThreshold(lodThreshold);
    }

    public static float sanitizeCloudDensity(float density) {
        return Math.max(0.0f, Float.isFinite(density) ? density : 0.0f);
    }

    public static float sanitizeCloudRenderScale(float scale) {
        return Math.max(MIN_CLOUD_RENDER_SCALE, Math.min(MAX_CLOUD_RENDER_SCALE,
                Float.isFinite(scale) ? scale : DEFAULT_CLOUD_RENDER_SCALE));
    }

    public static float sanitizeLodThreshold(float threshold) {
        float value = Float.isFinite(threshold) ? threshold : DEFAULT_LOD_THRESHOLD;
        return (float) Math.max(TerrainScale.MIN_TRANSITION, Math.min(TerrainScale.MAX_TRANSITION, value));
    }
}
