package net.rasanovum.viaromana.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.util.ResourceCompat;
import net.rasanovum.rosetta.client.CursorCompat;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.addons.builtin.destination.teleportmap.TeleportMapScreen;
import net.rasanovum.viaromana.client.gui.ChartingScreen;
import net.rasanovum.viaromana.client.gui.LinkSignScreen;
import net.rasanovum.viaromana.client.gui.GroupManagementScreen;
import net.rasanovum.viaromana.client.gui.WarpBlockScreen;
import org.lwjgl.system.MemoryUtil;

public class ClientCursorHandler {
    private static long customCursorHandle = 0;
    private static boolean isCustomCursorActive = false;
    private static boolean hasInitialized = false;

    private static final double CURSOR_SCALE = 2;
    private static final ResourceLocation CURSOR = RegistryCompat.getLocation("via_romana:textures/screens/cursor.png");

    private static void loadCursor(Minecraft mc) {
        hasInitialized = true;

        try (InputStream stream = ResourceCompat.open(mc.getResourceManager(), CURSOR);
                NativeImage image = NativeImage.read(stream)) {

            int newWidth = (int) (image.getWidth() * CURSOR_SCALE);
            int newHeight = (int) (image.getHeight() * CURSOR_SCALE);

            ByteBuffer textureBuffer = MemoryUtil.memAlloc(newWidth * newHeight * 4);

            try {
                for (int y = 0; y < newHeight; y++) {
                    for (int x = 0; x < newWidth; x++) {
                        int srcX = Math.min((int) (x / CURSOR_SCALE), image.getWidth() - 1);
                        int srcY = Math.min((int) (y / CURSOR_SCALE), image.getHeight() - 1);
                        int pixel = ClientCompat.nativeImageGetPixel(image, srcX, srcY);
                        //? if >=26.1
                        /*pixel = net.minecraft.util.ARGB.toABGR(pixel);*/
                        textureBuffer.putInt(pixel);
                    }
                }

                textureBuffer.flip();

                customCursorHandle = CursorCompat.create(newWidth, newHeight, textureBuffer, 0, 0);
            } finally {
                MemoryUtil.memFree(textureBuffer);
            }
        } catch (IOException e) {
            ViaRomana.LOGGER.warn("Custom Cursor allocation failed: {}", e.getMessage());
        }
    }

    public static void onClientTick() {
        Minecraft mc = Minecraft.getInstance();

        if (!hasInitialized) {
            loadCursor(mc);
        }
        if (customCursorHandle == 0L) return;

        var screen = ClientCompat.screen(mc);

        boolean shouldBeCustom = ViaRomanaConfig.enable_custom_cursor
                && (screen instanceof TeleportMapScreen
                        || screen instanceof LinkSignScreen
                        || screen instanceof GroupManagementScreen
                        || screen instanceof ChartingScreen
                        || screen instanceof WarpBlockScreen);

        if (shouldBeCustom != isCustomCursorActive) {
            CursorCompat.select(ClientCompat.windowHandle(mc.getWindow()), shouldBeCustom ? customCursorHandle : 0L);
            isCustomCursorActive = shouldBeCustom;
        }
    }

    public static void destroy() {
        if (customCursorHandle != 0) {
            if (isCustomCursorActive) {
                CursorCompat.select(ClientCompat.windowHandle(Minecraft.getInstance().getWindow()), 0L);
            }
            CursorCompat.destroy(customCursorHandle);
            customCursorHandle = 0L;
        }
        isCustomCursorActive = false;
        hasInitialized = false;
    }
}
