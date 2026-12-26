package net.rasanovum.cartography.client.gui;

//? if <26.1 {
import com.mojang.blaze3d.systems.RenderSystem;
import net.rasanovum.rosetta.client.render.LegacyRenderState;
import org.lwjgl.opengl.GL11;

final class MapFramebuffer {
    private MapFramebuffer() {}

    static void shaderPasses(int slots, Runnable passes) {
        var bindings = LegacyRenderState.saveShaderBindings(slots);
        LegacyRenderState.drawOffscreen(() -> {
            // Dithering changes the low bits of IDs packed into RGBA.
            boolean dither = GL11.glIsEnabled(GL11.GL_DITHER);
            GL11.glDisable(GL11.GL_DITHER);
            try (bindings) {
                try {
                    RenderSystem.disableBlend();
                    passes.run();
                } finally {
                    if (dither) {
                        GL11.glEnable(GL11.GL_DITHER);
                    }
                }
            }
        });
    }
}
//?}
