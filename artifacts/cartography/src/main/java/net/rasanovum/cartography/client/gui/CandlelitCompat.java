package net.rasanovum.cartography.client.gui;

import net.rasanovum.cartography.client.gui.MapRenderer.LightTint;

import java.lang.reflect.Method;

final class CandlelitCompat {
    private static final String API_CLASS = "net.rasanovum.candlelit.api.CandlelitApi";
    private static final long CACHE_NANOS = 50_000_000L;
    private static volatile boolean resolved;
    private static Method samplePlayerTint;
    private static Method red;
    private static Method green;
    private static Method blue;
    private static long lastSampleNanos;
    private static LightTint cachedTint = LightTint.WHITE;

    private CandlelitCompat() {
    }

    static LightTint samplePlayerTint() {
        resolve();
        if (samplePlayerTint == null) {
            return LightTint.WHITE;
        }
        long now = System.nanoTime();
        if (lastSampleNanos != 0L && now - lastSampleNanos < CACHE_NANOS) {
            return cachedTint;
        }
        try {
            Object tint = samplePlayerTint.invoke(null);
            LightTint sampled = tint == null
                    ? LightTint.WHITE
                    : new LightTint(
                            ((Number) red.invoke(tint)).floatValue(),
                            ((Number) green.invoke(tint)).floatValue(),
                            ((Number) blue.invoke(tint)).floatValue());
            lastSampleNanos = now;
            cachedTint = sampled;
            return sampled;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return LightTint.WHITE;
        }
    }

    private static void resolve() {
        if (resolved) {
            return;
        }
        try {
            Class<?> api = Class.forName(API_CLASS);
            Method sample = api.getMethod("samplePlayerTint");
            Class<?> tintClass = sample.getReturnType();
            Method r = tintClass.getMethod("red");
            Method g = tintClass.getMethod("green");
            Method b = tintClass.getMethod("blue");
            red = r;
            green = g;
            blue = b;
            samplePlayerTint = sample;
        } catch (ReflectiveOperationException | LinkageError ignored) {
            samplePlayerTint = null;
        } finally {
            resolved = true;
        }
    }
}
