package net.rasanovum.cartography.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;
import net.rasanovum.cartography.client.gui.MapAtmosphereSample.Color;
import net.rasanovum.cartography.client.gui.MapRenderer.LightTint;

public final class MapOverlayTintTest {
    private static final LightTint BLACK = new LightTint(0.0f, 0.0f, 0.0f);
    private static final LightTint MIDNIGHT = new LightTint(0.1f, 0.08f, 0.05f);

    public static void main(String[] args) {
        testAbgr();
        testLegacySample();
        testLightmap();
        testSunset();
        testRelativeDim();
        testCandlelitFallback();
        System.out.println("MapOverlayTintTest passed");
    }

    private static void testAbgr() {
        assertTint(MapOverlayTint.decodeAbgr(0xFF3366CC), 0.8f, 0.4f, 0.2f);
        assertTint(MapOverlayTint.decodeAbgr(0x013366CC), 0.8f, 0.4f, 0.2f);
        assert MapOverlayTint.decodeAbgr(0x003366CC).equals(LightTint.WHITE);
        assert MapOverlayTint.decodeAbgr(0xFF000000).equals(BLACK);
    }

    private static void testLegacySample() {
        Minecraft minecraft = Minecraft.getInstance();
        assert sample(minecraft, 0).equals(LightTint.WHITE);

        var effects = new DimensionSpecialEffects(Float.NaN, new float[]{ 1.0f, 0.5f, 0.25f, 0.8f });
        minecraft.level = new ClientLevel(effects, new Vec3(0, 0, 0), new DimensionType(true),
                0.4f, 0, 0.9f, 0.0f);
        minecraft.gameRenderer = new GameRenderer(null);
        assert sample(minecraft, 0).equals(LightTint.WHITE);
        minecraft.gameRenderer = new GameRenderer(new LightTexture(null));
        assert sample(minecraft, 0).equals(LightTint.WHITE);
        minecraft.gameRenderer = new GameRenderer(new LightTexture(new NativeImage(0, 16, 0xFF3366CC)));
        assert sample(minecraft, 0).equals(LightTint.WHITE);
        minecraft.gameRenderer = new GameRenderer(new LightTexture(new NativeImage(16, 15, 0xFF3366CC)));
        assert sample(minecraft, 0).equals(LightTint.WHITE);
        minecraft.gameRenderer = new GameRenderer(new LightTexture(new NativeImage(1, 16, 0xFF3366CC)));
        assert sample(minecraft, 1).equals(LightTint.WHITE);

        int[] pixels = new int[256];
        int surfaceRow = 15 * 16;
        pixels[surfaceRow] = 0xFF3366CC;
        for (int blockLight = 1; blockLight < 15; blockLight++) {
            pixels[surfaceRow + blockLight] = 0xFF000000 | (blockLight * 17);
        }
        pixels[surfaceRow + 15] = 0xFF33CC66;
        minecraft.gameRenderer = new GameRenderer(new LightTexture(new NativeImage(16, 16, pixels)));
        assertTint(sample(minecraft, 0), 0.8f, 0.352f, 0.164f);
        var suppliedSunset = new Color(0.0f, 0.5f, 1.0f, 1.0f);
        assertTint(MapOverlayTint.sample(minecraft, -1, suppliedSunset), 0.56f, 0.34f, 0.2f);
        assertTint(MapOverlayTint.sample(minecraft, 16, suppliedSunset), 0.4f, 0.8f, 0.2f);
        assertTint(MapOverlayTint.sample(minecraft, 0, null), 0.8f, 0.4f, 0.2f);
        assert sample(minecraft, Integer.MIN_VALUE).equals(sample(minecraft, 0));
        for (int blockLight = 1; blockLight < 15; blockLight++) {
            assertTint(sample(minecraft, blockLight), blockLight / 15.0f, 0.0f, 0.0f);
        }
        assertTint(sample(minecraft, 15), 0.4f, 0.8f, 0.2f);
        assert sample(minecraft, Integer.MAX_VALUE).equals(sample(minecraft, 15));
    }

    private static void testLightmap() {
        assertTint(MapOverlayTint.evaluateLightmap(MIDNIGHT, LightTint.WHITE, BLACK, BLACK, 0, 1.0f,
                1.0f, 0.0f, 0.0f, 0.0f, 0.5f), 1.0f, 1.0f, 1.0f);

        // Midnight at Moody, Default and Bright gamma settings.
        assertTint(MapOverlayTint.evaluateLightmap(MIDNIGHT, LightTint.WHITE, BLACK, BLACK, 0, 1.0f,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f), 0.1f, 0.08f, 0.05f);
        assertTint(MapOverlayTint.evaluateLightmap(MIDNIGHT, LightTint.WHITE, BLACK, BLACK, 0, 1.0f,
                0.0f, 0.0f, 0.0f, 0.0f, 0.5f), 0.22195f, 0.17756f, 0.110975f);
        assertTint(MapOverlayTint.evaluateLightmap(MIDNIGHT, LightTint.WHITE, BLACK, BLACK, 0, 1.0f,
                0.0f, 0.0f, 0.0f, 0.0f, 1.0f), 0.3439f, 0.27512f, 0.17195f);

        var sky = new LightTint(0.8f, 0.9f, 1.0f);
        var nightVision = new LightTint(0.6f, 0.1f, 0.8f);
        assertTint(MapOverlayTint.evaluateLightmap(MIDNIGHT, sky, nightVision, BLACK, 0, 1.0f,
                0.05f, 0.6f, 0.0f, 0.0f, 0.0f), 0.4f, 0.125f, 0.53f);
        assertTint(MapOverlayTint.evaluateLightmap(MIDNIGHT, sky, BLACK, BLACK, 0, 1.0f,
                0.0f, 0.0f, 1.0f, 0.0f, 0.0f), 0.07f, 0.048f, 0.03f);
        assertTint(MapOverlayTint.evaluateLightmap(MIDNIGHT, sky, BLACK, BLACK, 0, 1.0f,
                0.0f, 0.0f, 1.0f, 0.04f, 0.0f), 0.03f, 0.008f, 0.0f);
        assert MapOverlayTint.evaluateLightmap(MIDNIGHT, sky, BLACK, BLACK, 0, 1.0f,
                0.0f, 0.0f, 0.0f, 0.1f, 1.0f).equals(BLACK);

        var blockTint = new LightTint(0.9f, 0.45f, 0.15f);
        assert MapOverlayTint.evaluateLightmap(BLACK, BLACK, BLACK, blockTint, 0, 0.6f,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f).equals(BLACK);
        assertTint(MapOverlayTint.evaluateLightmap(BLACK, BLACK, BLACK, blockTint, 7, 0.6f,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f), 0.09696615f, 0.04869846f, 0.01652f);
        assertTint(MapOverlayTint.evaluateLightmap(BLACK, BLACK, BLACK, blockTint, 15, 0.6f,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f), 0.594f, 0.567f, 0.549f);
        assertTint(MapOverlayTint.evaluateLightmap(MIDNIGHT, sky, BLACK, blockTint, 15, 0.6f,
                0.05f, 0.0f, 1.0f, 0.04f, 0.0f), 0.4738f, 0.3752f, 0.3494f);
    }

    private static void testSunset() {
        var light = new LightTint(0.6f, 0.4f, 0.25f);
        assert MapOverlayTint.applySunset(light, new Color(1.0f, 0.5f, 0.25f, 0.0f), 0).equals(light);
        assert MapOverlayTint.applySunset(light, new Color(0.001f, 0.0f, 0.0f, 1.0f), 0).equals(light);
        var sunset = new Color(0.8f, 0.4f, 0.2f, 0.8f);
        assertTint(MapOverlayTint.applySunset(light, sunset, 0), 0.6f, 0.352f, 0.205f);
        assertTint(MapOverlayTint.applySunset(light, sunset, 7), 0.6f, 0.3744f, 0.226f);
        assert MapOverlayTint.applySunset(light, sunset, 15).equals(light);
        assertTint(MapOverlayTint.applySunset(LightTint.WHITE, new Color(0.25f, 0.5f, 1.0f, 1.0f), 0),
                0.775f, 0.85f, 1.0f);
    }

    private static void testRelativeDim() {
        var day = LightTint.WHITE;
        var night = new LightTint(0.30f, 0.35f, 0.42f);
        var litRoom = new LightTint(0.95f, 0.80f, 0.65f);
        var cave = new LightTint(0.28f, 0.20f, 0.18f);
        assert MapOverlayTint.relativeDim(day, day) == 1.0f;
        assert MapOverlayTint.relativeDim(night, night) == 1.0f;
        assert MapOverlayTint.relativeDim(litRoom, night) == 1.0f;
        assert MapOverlayTint.relativeDim(cave, day) == 0.28f;
        assert Math.abs(MapOverlayTint.relativeDim(cave, night) - 0.28f / 0.42f) < 0.00001f;
        assert MapOverlayTint.relativeDim(cave, BLACK) == 1.0f;
        assert MapOverlayTint.relativeDim(cave, new LightTint(0.001f, 0.0f, 0.0f)) == 1.0f;
        assert MapOverlayTint.relativeDim(BLACK, day) == 0.0f;
    }

    private static void testCandlelitFallback() {
        assert CandlelitCompat.samplePlayerTint().equals(LightTint.WHITE);
    }

    private static LightTint sample(Minecraft minecraft, int blockLight) {
        return MapOverlayTint.sample(minecraft, blockLight, MapAtmosphereSample.sampleSunset(minecraft.level));
    }

    private static void assertTint(LightTint actual, float red, float green, float blue) {
        assert Math.abs(actual.red() - red) < 0.00001f : actual;
        assert Math.abs(actual.green() - green) < 0.00001f : actual;
        assert Math.abs(actual.blue() - blue) < 0.00001f : actual;
    }
}
