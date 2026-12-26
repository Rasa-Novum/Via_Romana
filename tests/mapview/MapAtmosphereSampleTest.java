package net.rasanovum.cartography.client.gui;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;

public final class MapAtmosphereSampleTest {
    private static final Vec3 CLOUD_COLOR = new Vec3(0.1, 0.1, 0.15);
    private static final float[] SUNRISE = {1.0f, 0.5f, 0.25f, 0.8f};
    private static final float RAW_SKY = 0.4f * 0.95f + 0.05f;
    private static final MapAtmosphereSample.Color TRANSPARENT =
            new MapAtmosphereSample.Color(0.0f, 0.0f, 0.0f, 0.0f);

    public static void main(String[] args) {
        testClouds();
        testSkyLight();
        testSunset();
        testSunsetOnly();
        testSunDirection();
        System.out.println("MapAtmosphereSampleTest passed");
    }

    private static void testClouds() {
        MapAtmosphereSample absent = MapAtmosphereSample.sample(null);
        assert absent.equals(new MapAtmosphereSample(TRANSPARENT, 0.0f, TRANSPARENT, MapAtmosphereSample.Sun.NONE));
        assert !absent.hasClouds();

        MapAtmosphereSample noEffects = sample(null, true, 0, 0.0f);
        assert !noEffects.hasClouds();
        assert noEffects.skyLightFactor() == RAW_SKY;
        assert noEffects.sunset().equals(TRANSPARENT);

        MapAtmosphereSample noClouds = sample(new DimensionSpecialEffects(Float.NaN, SUNRISE), true, 0, 0.0f);
        assert !noClouds.hasClouds();
        assert noClouds.sunset().alpha() == 0.8f;

        MapAtmosphereSample legacy = sample(new DimensionSpecialEffects(128.0f, null), true, 0, 0.0f);
        assert legacy.hasClouds();
        assert legacy.cloud().equals(new MapAtmosphereSample.Color(0.1f, 0.1f, 0.15f, 1.0f));

        assert MapAtmosphereSample.fromCloudColor(1.0, 0.5, 0.25, 0.0f).equals(TRANSPARENT);
        assert MapAtmosphereSample.fromCloudColor(1.0, 0.5, 0.25, -0.2f).equals(TRANSPARENT);
        assert MapAtmosphereSample.fromCloudColor(-0.2, 0.5, 1.2, 0.4f)
                .equals(new MapAtmosphereSample.Color(0.0f, 0.5f, 1.0f, 0.5f));
        assert MapAtmosphereSample.fromCloudColor(1.0, 1.0, 1.0, 0.8f).alpha() == 1.0f;
        assert MapAtmosphereSample.fromCloudColor(0.0, 0.0, 0.0, 1.0f).alpha() == 1.0f;
    }

    private static void testSkyLight() {
        var effects = new DimensionSpecialEffects(128.0f, SUNRISE);
        assert sample(effects, true, 0, 0.0f).skyLightFactor() == RAW_SKY;
        assert sample(effects, true, 2, 0.0f).skyLightFactor() == 1.0f;

        MapAtmosphereSample noSky = sample(effects, false, 2, 0.0f);
        assert noSky.hasClouds();
        assert noSky.skyLightFactor() == 0.0f;
        assert noSky.sunset().equals(TRANSPARENT);
        assert noSky.sun().equals(MapAtmosphereSample.Sun.NONE);
    }

    private static void testSunset() {
        var effects = new DimensionSpecialEffects(128.0f, SUNRISE);
        assert sample(effects, true, 0, 0.0f).sunset()
                .equals(new MapAtmosphereSample.Color(1.0f, 0.5f, 0.25f, 0.8f));
        assert sample(effects, true, 0, 0.5f).sunset()
                .equals(new MapAtmosphereSample.Color(1.0f, 0.5f, 0.25f, 0.4f));
        assert sample(effects, true, 0, 1.5f).sunset().equals(TRANSPARENT);
        assert sample(effects, true, 0, -0.1f).sunset().alpha() == 0.8f;
        assert sample(new DimensionSpecialEffects(128.0f, null), true, 0, 0.0f).sunset().equals(TRANSPARENT);
        assert sample(new DimensionSpecialEffects(128.0f, new float[] {1.0f}), true, 0, 0.0f).sunset()
                .equals(TRANSPARENT);
        assert sample(new DimensionSpecialEffects(128.0f, new float[] {1.0f, 0.5f, 0.25f, -0.1f}),
                true, 0, 0.0f).sunset().equals(TRANSPARENT);
        assert MapAtmosphereSample.fromSunsetColor(1.2f, 0.5f, -0.2f, 1.2f, 1.0f)
                .equals(new MapAtmosphereSample.Color(1.0f, 0.5f, 0.0f, 1.0f));
    }

    private static void testSunsetOnly() {
        var effects = new DimensionSpecialEffects(128.0f, SUNRISE);
        assert MapAtmosphereSample.sampleSunset(null).equals(TRANSPARENT);
        assert MapAtmosphereSample.sampleSunset(new ClientLevel(effects, null, new DimensionType(false),
                0.4f, 0, 0.0f, 0.0f)).equals(TRANSPARENT);
        assert MapAtmosphereSample.sampleSunset(new ClientLevel(effects, null, new DimensionType(true),
                0.4f, 0, 0.0f, 1.0f)).equals(TRANSPARENT);
        assert MapAtmosphereSample.sampleSunset(new ClientLevel(effects, null, new DimensionType(true),
                0.4f, 0, 0.9f, 0.0f)).equals(new MapAtmosphereSample.Color(1.0f, 0.5f, 0.25f, 0.8f));
    }

    private static MapAtmosphereSample sample(DimensionSpecialEffects effects, boolean hasSkyLight, int flashTime, float rain) {
        return MapAtmosphereSample.sample(new ClientLevel(effects, CLOUD_COLOR, new DimensionType(hasSkyLight),
                0.4f, flashTime, 0.9f, rain));
    }

    private static void testSunDirection() {
        var noon = MapAtmosphereSample.fromSunAngle(0.0, 0.0f);
        assert noon.dirX() == 0.0f && Math.abs(noon.dirZ() - 0.233f) < 0.0005f;
        assert Math.abs(noon.elevation() - 0.972f) < 0.0005f && noon.strength() == 1.0f;
        var sunrise = MapAtmosphereSample.fromSunAngle(1.5 * Math.PI + 0.1, 0.0f);
        var sunset = MapAtmosphereSample.fromSunAngle(0.5 * Math.PI - 0.1, 0.0f);
        assert sunrise.dirX() > 0.95f && sunset.dirX() < -0.95f;
        assert sunrise.elevation() == sunset.elevation() && sunrise.elevation() < 0.1f;
        assert sunrise.strength() == sunset.strength() && sunset.strength() < 1.0f;
        assert MapAtmosphereSample.fromSunAngle(1.5 * Math.PI, 0.0f).dirX() > 0.95f;
        assert MapAtmosphereSample.fromSunAngle(0.5 * Math.PI, 0.0f).dirX() < -0.95f;

        var midnight = MapAtmosphereSample.fromSunAngle(Math.PI, 0.0f);
        assert Math.abs(midnight.dirX()) < 0.000001 && midnight.dirZ() == noon.dirZ();
        assert midnight.elevation() == noon.elevation() && midnight.strength() == 0.35f;

        float previousElevation = Float.POSITIVE_INFINITY;
        double previousGroundOffset = -1.0;
        double previousSunStep = -1.0;
        for (int degree = 0; degree <= 90; degree++) {
            double radians = Math.toRadians(degree);
            var sun = MapAtmosphereSample.fromSunAngle(radians, 0.0f);
            var moon = MapAtmosphereSample.fromSunAngle(Math.PI + radians, 0.0f);
            double horizontalLength = Math.hypot(sun.dirX(), sun.dirZ());
            assert Math.abs(Math.hypot(horizontalLength, sun.elevation()) - 1.0) < 0.000001;
            assert Math.abs(Math.hypot(Math.hypot(moon.dirX(), moon.dirZ()), moon.elevation()) - 1.0) < 0.000001;
            double groundOffset = horizontalLength * 60.0 / (sun.elevation() + 0.45);
            double sunStep = horizontalLength * 38.0 / (sun.elevation() + 0.50);
            assert sun.elevation() < previousElevation;
            assert groundOffset > previousGroundOffset && sunStep > previousSunStep;
            previousElevation = sun.elevation();
            previousGroundOffset = groundOffset;
            previousSunStep = sunStep;
        }
        assert previousElevation == 0.0f;
        assert Math.abs(previousGroundOffset - 60.0 / 0.45) < 0.0001;
        assert Math.abs(previousSunStep - 76.0) < 0.0001;

        for (double lightY : new double[] {0.0, 0.035, 0.07, 0.105, 0.14, 0.2}) {
            double radians = Math.acos(lightY);
            double horizon = Math.min(1.0, lightY / 0.14);
            double fade = horizon * horizon * (3.0 - 2.0 * horizon);
            assert Math.abs(MapAtmosphereSample.fromSunAngle(radians, 0.0f).strength() - fade) < 0.000001;
            assert Math.abs(MapAtmosphereSample.fromSunAngle(Math.PI + radians, 0.0f).strength() - 0.35 * fade) < 0.000001;
        }
        for (double horizon : new double[] {0.5 * Math.PI, 1.5 * Math.PI}) {
            var before = MapAtmosphereSample.fromSunAngle(horizon - 0.001, 0.0f);
            var after = MapAtmosphereSample.fromSunAngle(horizon + 0.001, 0.0f);
            var atHorizon = MapAtmosphereSample.fromSunAngle(horizon, 0.0f);
            assert atHorizon.elevation() == 0.0f && atHorizon.strength() == 0.0f;
            assert before.strength() > 0.0f && before.strength() < 0.001f;
            assert after.strength() > 0.0f && after.strength() < 0.001f;
            assert before.dirX() * after.dirX() < 0.0f;
        }
        assert MapAtmosphereSample.fromSunAngle(0.0, 0.5f).strength() == 0.725f;
        assert Math.abs(MapAtmosphereSample.fromSunAngle(0.0, 1.0f).strength() - 0.45f) < 0.000001f;
        assert Math.abs(MapAtmosphereSample.fromSunAngle(Math.PI, 1.0f).strength() - 0.1575f) < 0.000001f;
        var effects = new DimensionSpecialEffects(128.0f, SUNRISE);
        assert sample(effects, true, 0, 0.5f).sun()
                .equals(MapAtmosphereSample.fromSunAngle(0.9f * (2.0 * Math.PI), 0.5f));
    }
}
