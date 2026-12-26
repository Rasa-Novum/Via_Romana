package net.rasanovum.cartography.client.gui;

import net.minecraft.client.Minecraft;
import net.rasanovum.cartography.client.gui.MapRenderer.LightTint;
//? if <26.1 {
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.LightTexture;
import net.rasanovum.cartography.mixins.client.LightTextureAccessor;
//?} else {
/*import net.minecraft.client.renderer.state.LightmapRenderState;
import org.joml.Vector3fc;
*///?}

final class MapOverlayTint {
    private MapOverlayTint() {
    }

    static LightTint sample(Minecraft minecraft, int blockLight, MapAtmosphereSample.Color sunset) {
        if (minecraft.level == null) {
            return LightTint.WHITE;
        }
        int clampedLight = Math.max(0, Math.min(15, blockLight));

        //? if <26.1 {
        LightTexture texture = minecraft.gameRenderer.lightTexture();
        if (texture == null) {
            return LightTint.WHITE;
        }
        NativeImage pixels = ((LightTextureAccessor) texture).cartography$getLightPixels();
        if (pixels == null || pixels.getWidth() <= clampedLight || pixels.getHeight() <= 15) {
            return LightTint.WHITE;
        }
        LightTint light = decodeAbgr(pixels.getPixelRGBA(clampedLight, 15));
        //?} else {
        /*LightmapRenderState state = minecraft.gameRenderer.getGameRenderState().lightmapRenderState;
        if (state == null || state.ambientColor == null || state.skyLightColor == null
                || state.nightVisionColor == null || state.blockLightTint == null) {
            return LightTint.WHITE;
        }
        LightTint light = evaluateLightmap(rgb(state.ambientColor), rgb(state.skyLightColor), rgb(state.nightVisionColor),
                rgb(state.blockLightTint), clampedLight, state.blockFactor, state.skyFactor,
                state.nightVisionEffectIntensity, state.bossOverlayWorldDarkening,
                state.darknessEffectScale, state.brightness);
        *///?}

        return applySunset(light, sunset, clampedLight);
    }

    //? if >=26.1 {
    /*private static LightTint rgb(Vector3fc color) {
        return new LightTint(color.x(), color.y(), color.z());
    }
    *///?}

    static LightTint decodeAbgr(int abgr) {
        if ((abgr >>> 24) == 0) {
            return LightTint.WHITE;
        }
        return new LightTint((abgr & 0xFF) / 255.0f, ((abgr >>> 8) & 0xFF) / 255.0f,
                ((abgr >>> 16) & 0xFF) / 255.0f);
    }

    // Match vanilla's lightmap at sky light 15.
    static LightTint evaluateLightmap(LightTint ambient, LightTint sky, LightTint nightVision,
            LightTint blockTint, int blockLight, float blockFactor, float skyFactor,
            float nightVisionFactor, float bossDarkening, float darknessScale, float brightness) {
        float blockLevel = clamp01(blockLight / 15.0f);
        float blockBrightness = (blockLevel / (4.0f - 3.0f * blockLevel)) * blockFactor;
        float parabola = 2.0f * blockLevel - 1.0f;
        float mixToWhite = 0.9f * parabola * parabola;
        float blockRed = blockTint.red() + (1.0f - blockTint.red()) * mixToWhite;
        float blockGreen = blockTint.green() + (1.0f - blockTint.green()) * mixToWhite;
        float blockBlue = blockTint.blue() + (1.0f - blockTint.blue()) * mixToWhite;
        float red = Math.max(ambient.red(), nightVision.red() * nightVisionFactor) + sky.red() * skyFactor
                + blockRed * blockBrightness;
        float green = Math.max(ambient.green(), nightVision.green() * nightVisionFactor) + sky.green() * skyFactor
                + blockGreen * blockBrightness;
        float blue = Math.max(ambient.blue(), nightVision.blue() * nightVisionFactor) + sky.blue() * skyFactor
                + blockBlue * blockBrightness;

        red = clamp01(red + (red * 0.7f - red) * bossDarkening - darknessScale);
        green = clamp01(green + (green * 0.6f - green) * bossDarkening - darknessScale);
        blue = clamp01(blue + (blue * 0.6f - blue) * bossDarkening - darknessScale);

        float maxComponent = Math.max(red, Math.max(green, blue));
        if (maxComponent > 0.0f) {
            float inverted = 1.0f - maxComponent;
            float gammaFactor = (1.0f - inverted * inverted * inverted * inverted) / maxComponent;
            red = clamp01(red + (red * gammaFactor - red) * brightness);
            green = clamp01(green + (green * gammaFactor - green) * brightness);
            blue = clamp01(blue + (blue * gammaFactor - blue) * brightness);
        }
        return new LightTint(red, green, blue);
    }

    static LightTint applySunset(LightTint light, MapAtmosphereSample.Color sunset, int blockLight) {
        if (sunset == null || sunset.alpha() <= 0.0f) {
            return light;
        }
        float sunsetMax = Math.max(sunset.red(), Math.max(sunset.green(), sunset.blue()));
        if (sunsetMax <= 0.001f) {
            return light;
        }

        float strength = sunset.alpha() * 0.30f * (1.0f - clamp01(blockLight / 15.0f));
        return new LightTint(
                clamp01(light.red() * (1.0f + (sunset.red() / sunsetMax - 1.0f) * strength)),
                clamp01(light.green() * (1.0f + (sunset.green() / sunsetMax - 1.0f) * strength)),
                clamp01(light.blue() * (1.0f + (sunset.blue() / sunsetMax - 1.0f) * strength)));
    }

    static float relativeDim(LightTint local, LightTint outdoorSky) {
        float localPeak = Math.max(local.red(), Math.max(local.green(), local.blue()));
        float skyPeak = Math.max(outdoorSky.red(), Math.max(outdoorSky.green(), outdoorSky.blue()));
        return skyPeak <= 0.001f ? 1.0f : clamp01(localPeak / skyPeak);
    }

    private static float clamp01(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }
}
