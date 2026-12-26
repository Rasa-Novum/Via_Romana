package net.rasanovum.cartography.client.gui;

import net.rasanovum.cartography.map.biome.BiomeModel;
import net.rasanovum.cartography.map.BiomeRaster;
import java.util.concurrent.CompletableFuture;
//? if >=1.19.2 && <26.3 {
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.rosetta.util.RegistryCompat;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static net.rasanovum.cartography.client.gui.BiomeShaderSource.*;
//? if <26.1 {
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.Resource;
//?} else {
/*import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.textures.FilterMode;
import net.rasanovum.rosetta.client.render.GpuCompat;
*///?}
//?}

/** Resolve two quart-resolution layers to blocks without retaining their textures. */
public final class BiomeGpuBake implements AutoCloseable {
    //? if >=1.19.2 && <26.3 {
    private BiomeModel model;
    private BiomeModel failed;
    //? if <26.1 {
    private ShaderInstance resourceRevision;
    //?}
    private Program climate;
    private Program resolve;
    private MapRgbaTexture noise;
    private MapRgbaTexture tree;
    private MapRgbaTexture lower;
    private MapRgbaTexture upper;
    private MapRgbaTexture exact;
    private MapRgbaTexture palette;
    private BiomeRaster.Palette paletteRevision;
    //? if >=26.1 {
    /*private final MapQuadDraw quad = new MapQuadDraw();
    *///?}
    //? if >=26.1 {
    /*// RenderPipeline caches are device-owned. Reuse identical graphs across worlds and resets.
    private static final Map<String, RenderPipeline> pipelines = new HashMap<>();
    *///?}

    public CompletableFuture<short[]> generate(BiomeModel next, BiomeRaster.Input input) {
        //? if <26.1 {
        if (resourceRevision != MapRenderer.mapCompositeShader) {
            releaseModel();
            failed = null;
            resourceRevision = MapRenderer.mapCompositeShader;
        }
        //?}
        if (next == null || failed == next) return CompletableFuture.completedFuture(null);
        try {
            if (next != model) useModel(next);
            var colors = input.palette();
            if (paletteRevision != colors) {
                palette = MapRgbaTexture.update(palette, "Biome climate aquatic flags", 256, 128, colors.biomes());
                paletteRevision = colors;
            }
            var plan = BiomeShaderSource.plan(model, input.sampleX(), input.sampleZ(), input.sampleEdge());
            lower = target(lower, "Biome lower quart", plan.quartEdge());
            upper = target(upper, "Biome upper quart", plan.quartEdge());
            exact = target(exact, "Biome block resolve", plan.nativeEdge());
            boolean blockWaterDepth = model.waterDepthGraph() != null;
            Runnable passes = () -> {
                draw(climate, lower, plan.low(), noise, tree, palette);
                draw(climate, upper, plan.high(), noise, tree, palette);
                if (blockWaterDepth) {
                    draw(resolve, exact, plan.block(), lower, upper, noise, palette);
                } else {
                    draw(resolve, exact, plan.block(), lower, upper);
                }
            };
            //? if <26.1 {
            MapFramebuffer.shaderPasses(blockWaterDepth ? Stage.RESOLVE_WATER.samplerCount : Stage.CLIMATE.samplerCount, passes);
            //?} else {
            /*passes.run();
            *///?}
            return exact.readBiomeIds();
        } catch (IOException | RuntimeException error) {
            Cartography.LOGGER.warn("GPU biome raster production unavailable; falling back to CPU", error);
            failed = next;
            releaseModel();
            return CompletableFuture.completedFuture(null);
        }
    }

    private static MapRgbaTexture target(MapRgbaTexture current, String label, int edge) {
        if (current != null && current.width == edge && current.height == edge) return current;
        if (current != null) current.close();
        return new MapRgbaTexture(label, edge, edge);
    }

    private static MapRgbaTexture table(MapRgbaTexture current, String label, int[] words) {
        int height = Math.max(1, (words.length + 255) / 256);
        return MapRgbaTexture.update(current, label, 256, height, Arrays.copyOf(words, 256 * height));
    }

    private void useModel(BiomeModel next) throws IOException {
        // Only a change in graph structure requires a new climate shader.
        if (climate == null || model == null || !model.graph().equals(next.graph())) {
            if (climate != null) climate.close();
            climate = null;
            climate = new Program(Stage.CLIMATE, BiomeShaderSource.climate(next.graph()));
        }
        if (resolve == null || model == null || !Objects.equals(model.waterDepthGraph(), next.waterDepthGraph())) {
            if (resolve != null) resolve.close();
            resolve = null;
            var stage = next.waterDepthGraph() == null ? Stage.RESOLVE : Stage.RESOLVE_WATER;
            resolve = new Program(stage, BiomeShaderSource.resolve(next.waterDepthGraph()));
        }
        noise = table(noise, "Biome seed", next.noise());
        tree = table(tree, "Biome parameter tree", next.tree());
        model = next;
    }

    private final class Program implements AutoCloseable {
        //? if <26.1 {
        final ShaderInstance shader;
        Program(Stage stage, String body) throws IOException {
            String kind = stage.name().toLowerCase(Locale.ROOT);
            String name = "cartography_biome_" + kind + "_" + UUID.randomUUID().toString().replace("-", "");
            var manager = Minecraft.getInstance().getResourceManager();
            var resource = manager.getResourceOrThrow(RegistryCompat.getLocation("cartography:shaders/core/map_composite.json"));
            //? if <1.19.3 {
            /*var pack = resource.sourcePackId();
            *///?} else {
            var pack = resource.source();
            //?}
            var files = legacyFiles(name, body, stage);
            shader = new ShaderInstance(id -> {
                String source = files.get(id.getPath());
                return source == null ? manager.getResource(id) : Optional.of(new Resource(pack, () -> new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8))));
            }, name, DefaultVertexFormat.POSITION_TEX);
        }
        @Override public void close() { shader.close(); }
        //?} else {
        /*final RenderPipeline pipeline;
        final ShaderSource source;
        Program(Stage stage, String body) {
            String kind = stage.name().toLowerCase(Locale.ROOT);
            String key = kind + body;
            var existing = pipelines.get(key);
            if (existing == null) {
                if (pipelines.size() >= 64) throw new IllegalStateException("Biome pipeline cache is full");
                String name = "cartography:pipeline/biome_" + kind + "_" + UUID.nameUUIDFromBytes(body.getBytes(StandardCharsets.UTF_8)).toString();
                var location = RegistryCompat.getLocation(name);
                existing = GpuCompat.bindings(GpuCompat.quads(RenderPipeline.builder(), DefaultVertexFormat.POSITION_TEX), stage.samplers(), "MapUniforms")
                        .withLocation(location).withVertexShader(location).withFragmentShader(location)
                        .withColorTargetState(ColorTargetState.DEFAULT).withCull(false).build();
            }
            pipeline = existing;
            String v = vertex("#version 330");
            String f = fragment("#version 330", body, true, stage);
            source = (id, type) -> type == ShaderType.VERTEX ? v : f;
            ensureCompiled();
            pipelines.put(key, pipeline);
        }
        void ensureCompiled() {
            if (!RenderSystem.getDevice().precompilePipeline(pipeline, source).isValid()) throw new IllegalStateException("Biome GPU shader compilation failed");
        }
        @Override public void close() {}
        *///?}
    }

    private void draw(Program program, MapRgbaTexture target, float[] params, MapRgbaTexture... textures) {
        //? if <26.1 {
        RenderSystem.setShader(() -> program.shader);
        for (int i = 0; i < UNIFORMS.length; i++) program.shader.safeGetUniform(UNIFORMS[i]).set(params[i * 4], params[i * 4 + 1], params[i * 4 + 2], params[i * 4 + 3]);
        for (int i = 0; i < textures.length; i++) RenderSystem.setShaderTexture(i, textures[i].textureId());
        target.bindTarget();
        MapQuadDraw.drawLegacy(-1, -1, 1, 1);
        //?} else {
        /*program.ensureCompiled();
        var uniforms = quad.uploadUniforms(64, data -> {
            for (float value : params) data.putFloat(value);
        });
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        quad.drawModern(target.textureView(), null, program.pipeline, -1, -1, 2, 2, null, uniforms, pass -> {
            for (int i = 0; i < textures.length; i++) GpuCompat.bindTexture(pass, "Sampler" + i, textures[i].textureView(), sampler);
        });
        *///?}
    }

    private void releaseModel() {
        if (climate != null) climate.close();
        if (resolve != null) resolve.close();
        climate = resolve = null;
        if (noise != null) noise.close();
        if (tree != null) tree.close();
        noise = tree = null;
        model = null;
    }

    @Override public void close() {
        releaseModel();
        failed = null;
        for (var texture : new MapRgbaTexture[]{lower, upper, exact, palette}) {
            if (texture != null) texture.close();
        }
        lower = upper = exact = palette = null;
        paletteRevision = null;
        //? if >=26.1 {
        /*quad.close();
        *///?}
    }
    //?} else {
    /*public CompletableFuture<short[]> generate(BiomeModel model, BiomeRaster.Input input) { return CompletableFuture.completedFuture(null); }
    @Override public void close() {}
    *///?}
}
