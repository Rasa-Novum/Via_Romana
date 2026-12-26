package net.rasanovum.cartography.client.gui;

import com.mojang.blaze3d.pipeline.TextureTarget;
import static org.lwjgl.opengl.GL33.*;

/** Legacy game framebuffer must survive scratch-target destruction during a LOD change. */
public final class FramebufferRegression {
    public static void verify() {
        var frame = new TextureTarget(64, 64, false, false);
        var unguarded = new TextureTarget(8, 8, false, false);
        var scratch = new TextureTarget(8, 8, false, false);
        try {
            frame.bindWrite(true);
            int framebuffer = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
            if (framebuffer == 0) throw new AssertionError("Frame target was not bound");
            unguarded.destroyBuffers();
            if (glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING) == framebuffer) {
                throw new AssertionError("Original unguarded destruction did not reproduce binding loss");
            }
            frame.bindWrite(true);
            MapFramebuffer.shaderPasses(0, scratch::destroyBuffers);
            if (glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING) != framebuffer) {
                throw new AssertionError("Scratch destruction lost the frame binding");
            }
            int[] viewport = new int[4];
            glGetIntegerv(GL_VIEWPORT, viewport);
            if (viewport[2] != 64 || viewport[3] != 64) {
                throw new AssertionError("Scratch destruction changed the frame viewport");
            }
            System.out.println("Reproduced unguarded framebuffer loss; guarded destruction preserved game framebuffer and viewport");
        } finally {
            frame.destroyBuffers();
        }
    }
}
