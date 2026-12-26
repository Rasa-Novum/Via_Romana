package net.rasanovum.cartography.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.client.map.MapViewportConfig.TileSet;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.rosetta.util.ResourceCompat;

import java.io.IOException;
import java.util.*;

final class MapParchment {
    private static final Map<TileSet, MapRgbaTexture> STRIPS = new HashMap<>();

    /** Scale the logical background independently of the texture resolution. */
    record BackgroundLayout(int tilesWide, int tilesHigh, int tileSize) {
        static BackgroundLayout forMap(MapArea metadata, TileSet tiles) {
            int width = metadata.worldWidth();
            int height = metadata.worldHeight();
            int baseTile = Math.max(1, tiles.tilePixels());
            for (int scale = 1; ; scale *= 2) {
                int tileSize = baseTile * scale;
                int padding = (int) Math.ceil(tileSize * 0.4f);
                int tilesWide = Math.max(3, (int) ((width + 2L * padding + tileSize - 1) / tileSize));
                int tilesHigh = Math.max(3, (int) ((height + 2L * padding + tileSize - 1) / tileSize));
                if ((tilesWide <= 18 && tilesHigh <= 18) || scale >= (1 << 24)) {
                    return new BackgroundLayout(tilesWide, tilesHigh, tileSize);
                }
            }
        }
    }

    static MapRgbaTexture strip(TileSet tiles) {
        return STRIPS.computeIfAbsent(tiles, MapParchment::loadStrip);
    }

    private static MapRgbaTexture loadStrip(TileSet tiles) {
        List<ResourceLocation> assets = new ArrayList<>(tiles.corners().subList(0, 4));
        assets.addAll(tiles.edges());
        assets.addAll(tiles.centers());
        int px = tiles.tilePixels();
        int[] pixels = new int[assets.size() * px * px];
        var resources = Minecraft.getInstance().getResourceManager();
        for (int slot = 0; slot < assets.size(); slot++) {
            ResourceLocation asset = assets.get(slot);
            try (var stream = ResourceCompat.open(resources, asset);
                 NativeImage image = NativeImage.read(stream)) {
                for (int y = 0; y < px; y++) {
                    for (int x = 0; x < px; x++) {
                        int pixel = ClientCompat.nativeImageGetPixel(image, x, y);
                        //? if >=26.1 {
                        /*pixel = (pixel & 0xff00ff00) | ((pixel & 0xff) << 16) | ((pixel >>> 16) & 0xff);
                        *///?}
                        pixels[(slot * px + y) * px + x] = pixel;
                    }
                }
            } catch (IOException error) {
                Cartography.LOGGER.error("Failed to load background tile: {}", asset, error);
            }
        }
        return MapRgbaTexture.update(null, "Map parchment strip", px, assets.size() * px, pixels);
    }

    static void clearCache() {
        STRIPS.values().forEach(MapRgbaTexture::close);
        STRIPS.clear();
    }

    record Grid(TileSet tiles, int wide, int high, long seed) {
        void emit(BufferBuilder buffer, float x, float y, float width, float height) {
            int edges = tiles.edges().size();
            int centers = tiles.centers().size();
            int slots = 4 + edges + centers;
            Random random = new Random();
            for (int ty = 0; ty < high; ty++) {
                for (int tx = 0; tx < wide; tx++) {
                    random.setSeed(seed + (long) ty * wide + tx);
                    boolean top = ty == 0;
                    boolean bottom = ty == high - 1;
                    boolean left = tx == 0;
                    boolean right = tx == wide - 1;
                    int slot;
                    int rotation = 0;
                    if ((top || bottom) && (left || right)) {
                        slot = (bottom ? 2 : 0) + (right ? 1 : 0);
                    } else {
                        slot = 4 + random.nextInt(edges);
                        if (right) rotation = 1;
                        else if (bottom) rotation = 2;
                        else if (left) rotation = 3;
                        else if (!top) slot = 4 + edges + random.nextInt(centers);
                    }
                    MapQuadDraw.emitQuad(buffer, x + width * tx / wide, y + height * ty / high,
                            x + width * (tx + 1) / wide, y + height * (ty + 1) / high,
                            (float) slot / slots, (float) (slot + 1) / slots, rotation);
                }
            }
        }
    }
}
