package net.rasanovum.cartography.client.gui;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
//? if <26.1 {
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.client.render.LegacyRenderState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
//?} else {
/*import com.mojang.blaze3d.pipeline.RenderTarget;
import java.util.List;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.state.WindowRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.rasanovum.rosetta.client.render.GpuCompat;
*///?}

public final class MapOverlayTarget implements AutoCloseable {
    private TextureTarget target;

    //? if <26.1 {
    private static MapOverlayTarget active;
    private int offsetX;
    private int offsetY;

    /** The caller must hold both the offscreen and shader binding scopes. */
    TextureTarget renderOffscreen(GuiGraphics graphics, MapViewport viewport, int scale, Runnable draw) {
        var main = Minecraft.getInstance().getMainRenderTarget();
        target = MapQuadDraw.resizeTarget(target, "Cartography overlays",
                viewport.clipWidth() * scale, viewport.clipHeight() * scale, false, false);
        target.bindWrite(false);
        RenderSystem.clearColor(0, 0, 0, 0);
        RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT, Minecraft.ON_OSX);
        // Keep the screen projection when fitting the clip to the smaller target.
        offsetX = -viewport.clipX() * scale;
        offsetY = target.height - main.height + viewport.clipY() * scale;
        RenderSystem.viewport(offsetX, offsetY, main.width, main.height);
        float[] color = RenderSystem.getShaderColor();
        float cr = color[0];
        float cg = color[1];
        float cb = color[2];
        float ca = color[3];
        MapOverlayTarget previous = active;
        active = this;
        try {
            RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            MapQuadDraw.enableAlphaBlend();
            draw.run();
        } finally {
            try {
                GuiCompat.flush(graphics);
            } finally {
                active = previous;
                RenderSystem.setShaderColor(cr, cg, cb, ca);
            }
        }
        return target;
    }

    public static int scissorX(int x) {
        return active == null ? x : x + active.offsetX;
    }

    public static int scissorY(int y) {
        return active == null ? y : y + active.offsetY;
    }

    public static boolean preservesCoverage() {
        return active != null;
    }

    static void drawIntermediate(Runnable draw) {
        MapOverlayTarget previous = active;
        active = null;
        try {
            LegacyRenderState.drawOffscreen(draw);
        } finally {
            active = previous;
        }
    }
    //?} else {
    /*private GuiRenderer renderer;
    private final WindowRenderState window = new WindowRenderState();

    public interface GuiTarget {
        void cartography$setTarget(RenderTarget target, WindowRenderState window, GuiRenderState state);
    }

    TextureTarget render(GuiRenderState state, MapViewport viewport, int scale) {
        var minecraft = Minecraft.getInstance();
        if (renderer == null) {
            //? if >=26.2 {
            renderer = new GuiRenderer(new GuiRenderState(), minecraft.gameRenderer.featureRenderDispatcher(), List.of());
            //?} else {
            var dispatcher = minecraft.gameRenderer.getFeatureRenderDispatcher();
            renderer = new GuiRenderer(new GuiRenderState(), minecraft.renderBuffers().bufferSource(),
                    dispatcher.getSubmitNodeStorage(), dispatcher, List.of());
            //?}
        }
        window.width = viewport.clipWidth() * scale;
        window.height = viewport.clipHeight() * scale;
        window.guiScale = scale;
        target = MapQuadDraw.resizeTarget(target, "Cartography overlays", window.width, window.height, true, false);
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        GpuCompat.clearColorAndDepth(encoder, target.getColorTexture(), 0, target.getDepthTexture(),
                //? if >=26.3 {
                0.0
                //?} else {
                1.0
                //?}
        );
        GpuCompat.submit(encoder);
        var projection = RenderSystem.getProjectionMatrixBuffer();
        var projectionType = RenderSystem.getProjectionType();
        GuiTarget destination = (GuiTarget) renderer;
        destination.cartography$setTarget(target, window, state);
        try {
            //? if >=26.2 {
            renderer.render();
            //?} else {
            renderer.render(RenderSystem.getShaderFog());
            //?}
        } finally {
            destination.cartography$setTarget(null, null, null);
            if (projection != null) RenderSystem.setProjectionMatrix(projection, projectionType);
        }
        return target;
    }
    *///?}

    @Override
    public void close() {
        if (target != null) {
            //? if <26.1 {
            LegacyRenderState.drawOffscreen(target::destroyBuffers);
            //?} else {
            /*target.destroyBuffers();
            *///?}
            target = null;
        }
        //? if >=26.1 {
        /*if (renderer != null) {
            renderer.close();
            renderer = null;
        }
        *///?}
    }
}
