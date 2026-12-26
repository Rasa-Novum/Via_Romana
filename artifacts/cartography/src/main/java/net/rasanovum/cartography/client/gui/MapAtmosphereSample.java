package net.rasanovum.cartography.client.gui;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
//? if <26.1 {
import net.minecraft.client.renderer.DimensionSpecialEffects;
//?} else {
/*import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.rasanovum.rosetta.util.ClientCompat;
//? if <26.3 {
import net.minecraft.util.ARGB;
//?} else {
import org.joml.Vector4fc;
//?}
*///?}

record MapAtmosphereSample(Color cloud, float skyLightFactor, Color sunset, Sun sun) {
    private static final Color TRANSPARENT = new Color(0.0f, 0.0f, 0.0f, 0.0f);
    private static final MapAtmosphereSample ABSENT = new MapAtmosphereSample(TRANSPARENT, 0.0f, TRANSPARENT, Sun.NONE);
    private static final float VANILLA_CLOUD_ALPHA = 0.8f;

    static MapAtmosphereSample sample(ClientLevel level) {
        if (level == null) {
            return ABSENT;
        }

        //? if <26.1 {
        DimensionSpecialEffects effects = level.effects();
        Color cloud = sampleCloudColor(level, effects);
        //?} else {
        /*AttributeSampler attributes = new AttributeSampler(level);
        Color cloud = sampleCloudColor(attributes);
        *///?}
        if (!hasSkyLight(level)) {
            return new MapAtmosphereSample(cloud, 0.0f, TRANSPARENT, Sun.NONE);
        }

        float rainAttenuation = rainAttenuation(level);
        //? if <26.1 {
        float skyLightFactor = level.getSkyFlashTime() > 0
                ? 1.0f : clamp01(level.getSkyDarken(1.0f) * 0.95f + 0.05f);
        float timeOfDay = level.getTimeOfDay(1.0f);
        Color sunset = sampleSunsetColor(effects, timeOfDay, rainAttenuation);
        double sunAngle = timeOfDay * (2.0 * Math.PI);
        //?} else {
        /*float skyLightFactor = clamp01(attributes.sample(EnvironmentAttributes.SKY_LIGHT_FACTOR));
        Color sunset = sampleSunsetColor(attributes, rainAttenuation);
        double sunAngle = Math.toRadians(attributes.sample(EnvironmentAttributes.SUN_ANGLE));
        *///?}
        return new MapAtmosphereSample(cloud, skyLightFactor, sunset, fromSunAngle(sunAngle, 1.0f - rainAttenuation));
    }

    static Sun fromSunAngle(double radians, float rainLevel) {
        double rawX = -Math.sin(radians);
        double rawY = Math.cos(radians);
        if (Math.abs(rawY) < 1.0e-12) {
            rawY = 0.0;
        }
        boolean moon = rawY < 0.0;
        double lightX = moon ? -rawX : rawX;
        double lightY = Math.abs(rawY);
        double tiltZ = 0.24;
        double length = Math.sqrt(lightX * lightX + tiltZ * tiltZ + lightY * lightY);
        float horizon = clamp01(lightY / 0.14);
        float fade = horizon * horizon * (3.0f - 2.0f * horizon);
        float strength = (moon ? 0.35f : 1.0f) * fade * (1.0f - 0.55f * clamp01(rainLevel));
        float elevation = (float) (lightY / length);
        return new Sun((float) (lightX / length), (float) (tiltZ / length), elevation, strength);
    }

    static Color sampleSunset(ClientLevel level) {
        if (!hasSkyLight(level)) {
            return TRANSPARENT;
        }
        float rainAttenuation = rainAttenuation(level);
        if (rainAttenuation <= 0.0f) {
            return TRANSPARENT;
        }
        //? if <26.1 {
        return sampleSunsetColor(level.effects(), level.getTimeOfDay(1.0f), rainAttenuation);
        //?} else {
        /*return sampleSunsetColor(new AttributeSampler(level), rainAttenuation);
        *///?}
    }

    private static boolean hasSkyLight(ClientLevel level) {
        return level != null && level.dimensionType().hasSkyLight();
    }

    private static float rainAttenuation(ClientLevel level) {
        return 1.0f - clamp01(level.getRainLevel(1.0f));
    }

    //? if <26.1 {
    private static Color sampleCloudColor(ClientLevel level, DimensionSpecialEffects effects) {
        if (effects == null || Float.isNaN(effects.getCloudHeight())) {
            return TRANSPARENT;
        }
        Vec3 rgb = level.getCloudColor(1.0f);
        return fromCloudColor(rgb.x, rgb.y, rgb.z, 1.0f);
    }

    private static Color sampleSunsetColor(DimensionSpecialEffects effects, float timeOfDay, float rainAttenuation) {
        if (effects == null || rainAttenuation <= 0.0f) {
            return TRANSPARENT;
        }
        float[] sunrise = effects.getSunriseColor(timeOfDay, 1.0f);
        if (sunrise == null || sunrise.length < 4) {
            return TRANSPARENT;
        }
        return fromSunsetColor(sunrise[0], sunrise[1], sunrise[2], sunrise[3], rainAttenuation);
    }
    //?} else {
    /*private static Color sampleCloudColor(AttributeSampler attributes) {
        Color color = unpackColor(attributes.sample(EnvironmentAttributes.CLOUD_COLOR));
        return fromCloudColor(color.red(), color.green(), color.blue(), color.alpha());
    }

    private static Color sampleSunsetColor(AttributeSampler attributes, float rainAttenuation) {
        if (rainAttenuation <= 0.0f) {
            return TRANSPARENT;
        }
        Color color = unpackColor(attributes.sample(EnvironmentAttributes.SUNRISE_SUNSET_COLOR));
        return fromSunsetColor(color.red(), color.green(), color.blue(), color.alpha(), rainAttenuation);
    }

    //? if >=26.3 {
    private static Color unpackColor(Vector4fc color) {
        return new Color(color.x(), color.y(), color.z(), color.w());
    }
    //?} else {
    private static Color unpackColor(int color) {
        return new Color(ARGB.red(color) / 255.0f, ARGB.green(color) / 255.0f,
                ARGB.blue(color) / 255.0f, ARGB.alpha(color) / 255.0f);
    }
    //?}

    private static final class AttributeSampler {
        private final ClientLevel level;
        private final EnvironmentAttributeProbe probe;
        private final Vec3 fallbackPosition;

        private AttributeSampler(ClientLevel level) {
            this.level = level;
            Minecraft minecraft = Minecraft.getInstance();
            Camera camera = ClientCompat.mainCamera(minecraft);
            probe = camera != null && camera.isInitialized() ? camera.attributeProbe() : null;
            fallbackPosition = probe == null && minecraft.player != null ? minecraft.player.position() : Vec3.ZERO;
        }

        private <T> T sample(EnvironmentAttribute<T> attribute) {
            if (probe != null) {
                return probe.getValue(attribute, 1.0f);
            }
            return level.environmentAttributes().getValue(attribute, fallbackPosition);
        }
    }
    *///?}

    static Color fromCloudColor(double red, double green, double blue, float alpha) {
        return fromColor(red, green, blue, alpha / VANILLA_CLOUD_ALPHA);
    }

    static Color fromSunsetColor(float red, float green, float blue, float alpha, float rainAttenuation) {
        return fromColor(red, green, blue, alpha * rainAttenuation);
    }

    private static Color fromColor(double red, double green, double blue, float alpha) {
        if (!(alpha > 0.0f)) {
            return TRANSPARENT;
        }
        return new Color(clamp01(red), clamp01(green), clamp01(blue), clamp01(alpha));
    }

    boolean hasClouds() {
        return cloud.alpha() > 0.0f;
    }

    private static float clamp01(double value) {
        return (float) Math.max(0.0, Math.min(1.0, value));
    }

    record Color(float red, float green, float blue, float alpha) {}

    record Sun(float dirX, float dirZ, float elevation, float strength) {
        static final Sun NONE = new Sun(0.0f, 0.0f, 1.0f, 0.0f);
    }
}
