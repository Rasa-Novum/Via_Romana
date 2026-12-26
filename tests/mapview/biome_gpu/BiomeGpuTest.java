import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL40.*;

import com.mojang.datafixers.util.Pair;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Proxy;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import java.util.*;
import java.util.function.UnaryOperator;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.levelgen.*;
import net.rasanovum.cartography.client.gui.BiomeShaderSource;
import net.rasanovum.cartography.map.BiomeRaster;
import net.rasanovum.cartography.map.biome.BiomeCompilerFixture;
import net.rasanovum.cartography.map.biome.ClimateCompiler;
import net.rasanovum.cartography.map.biome.ClimateTree;

/** Real 1.21.1 registries, seeded Minecraft climate functions, and GPU parity, not an imitation world generator. */
public final class BiomeGpuTest {
    static final class Tree {
        final List<Integer> words = new ArrayList<>();
        final Map<ResourceKey<Biome>, Integer> ids = new LinkedHashMap<>();

        Tree(Climate.ParameterList<ResourceKey<Biome>> list) {
            int[] exported = ClimateTree.export(list, key -> ids.computeIfAbsent(key, k -> ids.size() + 1));
            for (int value : exported) words.add(value);
        }
    }

    private static double time(Runnable action) {
        long[] samples = new long[7];
        int query = glGenQueries();
        for (int i = -2; i < samples.length; i++) {
            glBeginQuery(GL_TIME_ELAPSED, query);
            action.run();
            glEndQuery(GL_TIME_ELAPSED);
            long ns = glGetQueryObjectui64(query, GL_QUERY_RESULT);
            if (i >= 0) samples[i] = ns;
        }
        glDeleteQueries(query);
        Arrays.sort(samples);
        return samples[samples.length / 2] / 1e6;
    }

    private static DensityFunction[] climateRoots(Climate.Sampler sampler) {
        return new DensityFunction[] {
            sampler.temperature(),
            sampler.humidity(),
            sampler.continentalness(),
            sampler.erosion(),
            sampler.depth(),
            sampler.weirdness()
        };
    }

    private static int[] values(Climate.TargetPoint p) {
        return new int[] {
            (int) p.temperature(),
            (int) p.humidity(),
            (int) p.continentalness(),
            (int) p.erosion(),
            (int) p.depth(),
            (int) p.weirdness()
        };
    }

    private static long distance(Climate.ParameterPoint p, int[] q) {
        Climate.Parameter[] parameters = {
            p.temperature(), p.humidity(), p.continentalness(), p.erosion(), p.depth(), p.weirdness()
        };
        long total = p.offset() * p.offset();
        for (int i = 0; i < 6; i++) {
            long d = parameters[i].distance(q[i]);
            total += d * d;
        }
        return total;
    }

    private static boolean tied(
            Climate.ParameterList<ResourceKey<Biome>> list, Tree tree, int[] climate, int expected, int actual) {
        long a = Long.MAX_VALUE;
        long b = Long.MAX_VALUE;
        for (var pair : list.values()) {
            int id = tree.ids.get(pair.getSecond());
            if (id == expected) a = Math.min(a, distance(pair.getFirst(), climate));
            if (id == actual) b = Math.min(b, distance(pair.getFirst(), climate));
        }
        return a == b && a != Long.MAX_VALUE;
    }

    private static void legacyShader(String name, String body, BiomeShaderSource.Stage stage) throws Exception {
        var files = BiomeShaderSource.legacyFiles(name, body, stage);
        var pack = (PackResources)Proxy.newProxyInstance(PackResources.class.getClassLoader(), new Class<?>[]{PackResources.class},
                (proxy, method, args) -> method.getReturnType() == String.class ? "biome-regression" : null);
        try (var shader = new ShaderInstance(id -> {
            String source = files.get(id.getPath());
            return source == null ? Optional.empty() : Optional.of(new Resource(pack, () -> new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8))));
        }, name, DefaultVertexFormat.POSITION_TEX)) {
            if (shader.getUniform("Grid") == null || shader.getUniform("DepthParams") == null)throw new AssertionError("Legacy shader uniforms missing");
        }
    }

    private static int productionProgram(String body, boolean modern, BiomeShaderSource.Stage stage) throws Exception {
        String version = modern ? "#version 330" : "#version 150";
        String vertex = version
                + "\nout vec2 texCoord;void main(){texCoord=vec2(float(gl_VertexID&1),float(gl_VertexID>>1));gl_Position=vec4(texCoord*2.0-1.0,0,1);}";
        String fragment = BiomeShaderSource.fragment(version, body, modern, stage);
        int program = glCreateProgram();
        int v = ProceduralGpuSpike.shader(GL_VERTEX_SHADER, vertex);
        int f = ProceduralGpuSpike.shader(GL_FRAGMENT_SHADER, fragment);
        glAttachShader(program, v);
        glAttachShader(program, f);
        glLinkProgram(program);
        if (glGetProgrami(program, GL_LINK_STATUS) == 0) throw new AssertionError(glGetProgramInfoLog(program));
        glDeleteShader(v);
        glDeleteShader(f);
        return program;
    }

    private static int productionTable(List<Integer> words) {
        byte[] bytes = new byte[256 * ((words.size() + 255) / 256) * 4];
        for (int i = 0; i < words.size(); i++) {
            int word = words.get(i);
            for (int j = 0; j < 4; j++) bytes[i * 4 + j] = (byte) (word >>> (8 * j));
        }
        return ProceduralGpuSpike.texture(256, bytes.length / (256 * 4), bytes);
    }

    private static void uniforms(int program, float... values) {
        for (int i = 0; i < BiomeShaderSource.UNIFORMS.length; i++)
            glUniform4f(
                    glGetUniformLocation(program, BiomeShaderSource.UNIFORMS[i]),
                    values[i * 4],
                    values[i * 4 + 1],
                    values[i * 4 + 2],
                    values[i * 4 + 3]);
    }

    private static void productionPass(int program, int target, int edge, int[] sources, float... values) {
        int fbo = ProceduralGpuSpike.framebuffer(target, edge, edge);
        glUseProgram(program);
        for (int i = 0; i < sources.length; i++) ProceduralGpuSpike.bind(program, i, "Sampler" + i, sources[i]);
        int uniformBlock = glGetUniformBlockIndex(program, "MapUniforms");
        int buffer = 0;
        if (uniformBlock != GL_INVALID_INDEX) {
            buffer = glGenBuffers();
            glBindBuffer(GL_UNIFORM_BUFFER, buffer);
            glBufferData(GL_UNIFORM_BUFFER, values, GL_STREAM_DRAW);
            glUniformBlockBinding(program, uniformBlock, 0);
            glBindBufferBase(GL_UNIFORM_BUFFER, 0, buffer);
        } else {
            uniforms(program, values);
        }
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        if (buffer != 0) glDeleteBuffers(buffer);
        glDeleteFramebuffers(fbo);
    }

    private static void productionRegression(
            HolderLookup.Provider registries,
            String label,
            ResourceKey<NoiseGeneratorSettings> settings,
            Climate.ParameterList<ResourceKey<Biome>> list,
            long seed,
            int sampleY,
            boolean submergedWater,
            int[] steps,
            UnaryOperator<Climate.Sampler> transform,
            boolean custom)
            throws Exception {
        int qy = (sampleY - 2) >> 2;
        var state = RandomState.create(
                registries
                        .lookupOrThrow(Registries.NOISE_SETTINGS)
                        .getOrThrow(settings)
                        .value(),
                registries.lookupOrThrow(Registries.NOISE),
                seed);
        var sampler = transform.apply(state.sampler());
        var compiler = new ClimateCompiler();
        boolean aligned = label.equals("Aligned 512");
        int x = custom || aligned ? -512 : 29_998_976;
        int z = custom || aligned ? 512 : -29_999_104;
        ResourceKey<Biome> customKey =
                ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("fixture", "custom_biome"));
        if (custom) {
            var replaced = list.findValue(sampler.sample((x + 128) >> 2, sampleY >> 2, (z + 128) >> 2));
            list = new Climate.ParameterList<>(list.values().stream()
                    .map(pair ->
                            Pair.of(pair.getFirst(), pair.getSecond().equals(replaced) ? customKey : pair.getSecond()))
                    .toList());
        }
        Tree tree = new Tree(list);
        String graph = compiler.emit(climateRoots(sampler));
        if (label.equals("Overworld")) {
            legacyShader("map_biome_climate_regression", BiomeShaderSource.climate(graph), BiomeShaderSource.Stage.CLIMATE);
            legacyShader("map_biome_resolve_regression", BiomeShaderSource.resolve(null), BiomeShaderSource.Stage.RESOLVE);
            System.out.println("Minecraft ShaderInstance dynamically loaded both production programs");
        }
        int climate = productionProgram(BiomeShaderSource.climate(graph), false, BiomeShaderSource.Stage.CLIMATE);
        int resolve = productionProgram(BiomeShaderSource.resolve(null), false, BiomeShaderSource.Stage.RESOLVE);
        glDeleteProgram(productionProgram(BiomeShaderSource.climate(graph), true, BiomeShaderSource.Stage.CLIMATE));
        glDeleteProgram(productionProgram(BiomeShaderSource.resolve(null), true, BiomeShaderSource.Stage.RESOLVE));
        int noise = productionTable(compiler.noiseWords);
        int parameters = productionTable(tree.words);
        int palette = ProceduralGpuSpike.texture(256, 128, new byte[256 * 128 * 4]);
        long zoom = BiomeManager.obfuscateSeed(seed);
        int[] chosen = new int[3];
        var dummy = registries.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
        var manager = new BiomeManager(
                (cx, cy, cz) -> {
                    chosen[0] = cx;
                    chosen[1] = cy;
                    chosen[2] = cz;
                    return dummy;
                },
                zoom);
        float[] shifts = new float[2];
        double sea = sampler.depth().compute(new DensityFunction.SinglePointContext(0, 63, 0));
        if (submergedWater)
            for (int layer = 0; layer < 2; layer++)
                shifts[layer] = (float)
                        (sea - sampler.depth().compute(new DensityFunction.SinglePointContext(0, (qy + layer) * 4, 0)));
        int count = 0;
        int ties = 0;
        int water = 0;
        int customSeen = 0;
        for (int step : steps) {
            int edge = aligned ? 512 : 264;
            int outputEdge = edge * step;
            int qx = (x - 2) >> 2;
            int qz = (z - 2) >> 2;
            int quartEdge =
                    Math.max(((x + outputEdge - 1 - 2) >> 2) - qx, ((z + outputEdge - 1 - 2) >> 2) - qz) + 2;
            int coarseX = x >> 3;
            int coarseZ = z >> 3;
            int lower = ProceduralGpuSpike.texture(quartEdge, quartEdge, null);
            int upper = ProceduralGpuSpike.texture(quartEdge, quartEdge, null);
            int output = ProceduralGpuSpike.texture(outputEdge, outputEdge, null);
            int[] sources = {noise, parameters, palette};
            Runnable draw = () -> {
                productionPass(
                        climate,
                        lower,
                        quartEdge,
                        sources,
                        qx,
                        qy,
                        qz,
                        quartEdge,
                        shifts[0],
                        submergedWater ? 1 : 0,
                        tree.words.size() / ClimateTree.WORDS,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0);
                productionPass(
                        climate,
                        upper,
                        quartEdge,
                        sources,
                        qx,
                        qy + 1,
                        qz,
                        quartEdge,
                        shifts[1],
                        submergedWater ? 1 : 0,
                        tree.words.size() / ClimateTree.WORDS,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0);
                productionPass(
                        resolve,
                        output,
                        outputEdge,
                        new int[] {lower, upper},
                        x,
                        1,
                        z,
                        outputEdge,
                        0,
                        sampleY,
                        coarseX,
                        coarseZ,
                        qx,
                        qy,
                        qz,
                        0,
                        (float) (zoom & 65535L),
                        (float) (zoom >>> 16 & 65535L),
                        (float) (zoom >>> 32 & 65535L),
                        (float) (zoom >>> 48 & 65535L));
            };
            double timing = time(draw);
            int fb = ProceduralGpuSpike.framebuffer(output, outputEdge, outputEdge);
            byte[] pixels = ProceduralGpuSpike.read(outputEdge, outputEdge);
            glDeleteFramebuffers(fb);
            for (int dz = 0; dz < edge; dz++)
                for (int dx = 0; dx < edge; dx++) {
                    int sx = dx * step + (dx % step);
                    int sz = dz * step + (dz % step);
                    int bx = x + sx;
                    int bz = z + sz;
                    int at = (sz * outputEdge + sx) * 4;
                    int actual = (pixels[at] & 255) | (pixels[at + 1] & 255) << 8;
                    manager.getBiome(new BlockPos(bx, sampleY, bz));
                    var expected = sampler.sample(chosen[0], chosen[1], chosen[2]);
                    int id = tree.ids.get(list.findValue(expected));
                    int rawId = actual & 32767;
                    if (id != rawId) {
                        if (!tied(list, tree, values(expected), id, rawId))
                            throw new AssertionError("Production biome mismatch " + bx + "," + bz + " step " + step
                                    + " expected " + id + " got " + rawId);
                        ties++;
                    }
                    float depth = (float) expected.depth() / 10000f + shifts[chosen[1] - qy];
                    if ((actual & 32768) != 0) water++;
                    if (custom && tree.ids.get(customKey) == rawId) customSeen++;
                    if (Math.abs(depth + .03) > .0002 && (submergedWater && depth < -.03) != ((actual & 32768) != 0))
                        throw new AssertionError("Production submerged mismatch");
                    count++;
                }
            System.out.printf(
                    "%s packed RGBA8 exact biome step %d: %d pixels, %.3f ms GPU%n", label, step, outputEdge * outputEdge, timing);
            glDeleteTextures(new int[] {lower, upper, output});
        }
        if (aligned) {
            var model = new net.rasanovum.cartography.map.biome.BiomeModel(graph,
                    compiler.noiseWords.stream().mapToInt(Integer::intValue).toArray(),
                    tree.words.stream().mapToInt(Integer::intValue).toArray(), sampleY, zoom, shifts[0], shifts[1], submergedWater, null, 63);
            packedRasterRegression(model, tree, climate, resolve, noise, parameters, x, z, sampler, list);
        }
        glDeleteTextures(new int[] {noise, parameters, palette});
        glDeleteProgram(climate);
        glDeleteProgram(resolve);
        if (custom && customSeen == 0) throw new AssertionError("Custom biome never selected");
        System.out.printf(
                "%s RGBA8 export/resolve: %d samples, %d optimal ties, %d submerged; both shader versions linked%n",
                label, count, ties, water);
    }

    private static void packedRasterRegression(net.rasanovum.cartography.map.biome.BiomeModel model,
                                               Tree tree, int climate, int resolve, int noise, int parameters, int worldX, int worldZ,
                                               Climate.Sampler sampler, Climate.ParameterList<ResourceKey<Biome>> biomeList)
            throws Exception {
        // Actual vanilla climate graph, synthetic per-biome material swatches for a controlled color/codec fixture.
        var profiles = new net.rasanovum.cartography.map.BiomePalette();
        for (var entry : tree.ids.entrySet()) {
            int id = entry.getValue();
            String key = entry.getKey().location().toString();
            boolean water = key.contains("ocean") || key.contains("river");
            int ground = water ? 48 : 4 * (4 + id % 30) + 1;
            byte[] swatch = new byte[1024];
            for (int z = 0; z < 32; z++) for (int x = 0; x < 32; x++)
                swatch[z * 32 + x] = (byte)(((x / 4 + z / 4) % 5 == 0 && !water) ? 84 : ground);
            int assigned = profiles.put(new net.rasanovum.cartography.map.BiomePalette.Entry(entry.getKey().location(),
                    (byte)ground, water, water ? new byte[0] : swatch));
            if (assigned != id)throw new AssertionError("Profile ID mismatch");
        }
        var producer = new net.rasanovum.cartography.map.BiomeRaster(profiles);
        var material = producer.gpuInput(worldX, worldZ, 512).palette();
        int palette = productionTable(Arrays.stream(material.biomes()).boxed().toList());
        long[] times = new long[12];
        byte[] full = produceRaster(model, producer, climate, resolve, noise, parameters, palette,
                worldX, worldZ, 512, times);
        byte[] subset = produceRaster(model, producer, climate, resolve, noise, parameters, palette,
                worldX + 128, worldZ + 128, 128, new long[0]);
        for (int z = 0; z < 128; z++) for (int x = 0; x < 128; x++) {
            if (full[(z + 128) * 512 + 128 + x] != subset[z * 128 + x]) throw new AssertionError("Persisted region seam at " + x + "," + z);
        }
        var colors = new java.util.HashSet<Byte>();
        for (byte value : full) colors.add(value);
        if (colors.size() < 3 || colors.contains((byte)0))throw new AssertionError("Packed region missing material detail " + colors);
        long[] compression = new long[12];
        int encodedSize = 0;
        byte[] raw = new byte[128 + full.length];
        Arrays.fill(raw, 0, 128, (byte)255);
        int offset = 128;
        for (int cz = 0; cz < 32; cz++) for (int cx = 0; cx < 32; cx++) for (int row = 0; row < 16; row++){
            System.arraycopy(full, (cz * 16 + row) * 512 + cx * 16, raw, offset, 16);
            offset += 16;
        }
        for (int i = 0; i < compression.length; i++){
            long t = System.nanoTime();
            byte[] encoded = net.rasanovum.cartography.map.terrain.TerrainSectionCodec.encode(1, raw);
            compression[i] = System.nanoTime() - t;
            encodedSize = encoded.length;
            if (!Arrays.equals(raw, net.rasanovum.cartography.map.terrain.TerrainSectionCodec.decode(encoded, raw.length)))
                throw new AssertionError("Raster section encoding mismatch");
        }
        Arrays.sort(times);
        Arrays.sort(compression);
        System.out.printf("Server 512x512 packed raster: %d colors, %.3f ms GPU + readback + CPU material (wall), %.3f ms canonical compression, %d/%d bytes, crop and codec parity passed%n",
                colors.size(), times[times.length / 2] / 1e6, compression[compression.length / 2] / 1e6, encodedSize, raw.length);
        int sampleY = model.sampleY() >> 2;
        var cpuSampler = (net.rasanovum.cartography.map.BiomeRaster.Sampler)(bx, bz) -> {
            var target = sampler.sample(bx >> 2, sampleY, bz >> 2);
            int id = tree.ids.get(biomeList.findValue(target));
            if (model.water() && !profiles.entry(id).aquatic()
                    && sampler.depth().compute(new DensityFunction.SinglePointContext(bx, model.seaLevel(), bz))
                    < BiomeRaster.SUBMERGED_DEPTH_THRESHOLD) {
                id |= 32768;
            }
            return id;
        };
        long[] cpuTimes = new long[7];
        for (int i = -3; i < cpuTimes.length; i++){
            long t = System.nanoTime();
            byte[] packed = net.rasanovum.cartography.map.RasterCpuFixture.render(producer, worldX, worldZ, 512, cpuSampler);
            if (packed.length != full.length)throw new AssertionError("CPU raster extent");
            if (i >= 0)cpuTimes[i] = System.nanoTime() - t;
        }
        Arrays.sort(cpuTimes);
        System.out.printf("Same 512x512 CPU fallback (8 workers, actual climate/8x8 plus full material raster): %.3f ms, before compression%n", cpuTimes[cpuTimes.length / 2] / 1e6);
        glDeleteTextures(palette);
    }

    private static byte[] produceRaster(net.rasanovum.cartography.map.biome.BiomeModel model,
                                       net.rasanovum.cartography.map.BiomeRaster producer,
                                       int climate, int resolve, int noise, int parameters,
                                       int palette, int x, int z, int edge, long[] times) {
        var input = producer.gpuInput(x, z, edge);
        var plan = BiomeShaderSource.plan(model, input.sampleX(), input.sampleZ(), input.sampleEdge());
        int lower = ProceduralGpuSpike.texture(plan.quartEdge(), plan.quartEdge(), null);
        int upper = ProceduralGpuSpike.texture(plan.quartEdge(), plan.quartEdge(), null);
        int exact = ProceduralGpuSpike.texture(plan.nativeEdge(), plan.nativeEdge(), null);
        byte[] packed = null;
        for (int i = -3; i < times.length; i++) {
            long start = System.nanoTime();
            productionPass(climate, lower, plan.quartEdge(), new int[]{noise, parameters, palette}, plan.low());
            productionPass(climate, upper, plan.quartEdge(), new int[]{noise, parameters, palette}, plan.high());
            productionPass(resolve, exact, plan.nativeEdge(), new int[]{lower, upper}, plan.block());
            int fb = ProceduralGpuSpike.framebuffer(exact, plan.nativeEdge(), plan.nativeEdge());
            byte[] rgba = ProceduralGpuSpike.read(plan.nativeEdge(), plan.nativeEdge());
            glDeleteFramebuffers(fb);
            short[] samples = new short[plan.nativeEdge() * plan.nativeEdge()];
            for (int at = 0; at < samples.length; at++) {
                if ((rgba[at * 4 + 3] & 255) != 255) throw new AssertionError("Invalid raster coverage");
                samples[at] = (short) ((rgba[at * 4] & 255) | (rgba[at * 4 + 1] & 255) << 8);
            }
            packed = net.rasanovum.cartography.map.BiomeRaster.renderExact(input, samples);
            if (i >= 0) times[i] = System.nanoTime() - start;
        }
        glDeleteTextures(new int[]{lower, upper, exact});
        return packed;
    }

    /** Compare the part of world capture that can actually move after Minecraft has resolved every column. */
    private static void worldPackingComparison() throws Exception {
        int edge = 512;
        int count = edge * edge;
        byte[] captured = new byte[count * 4];
        var random = new java.util.Random(73);
        for (int i = 0; i < count; i++){
            captured[i * 4] = (byte)(1 + random.nextInt(62)); // resolved MapColor family
            captured[i * 4 + 1] = (byte)(i % 8 == 0 ? 255 : i % 3 == 0 ? 1 + random.nextInt(12) : 0); // wall/water depth
            captured[i * 4 + 2] = (byte)(1 + random.nextInt(5)); // relief band + slope, biased by 1
            captured[i * 4 + 3] = (byte)random.nextInt(16);
        }
        String fragment = """
                #version 150
                uniform sampler2D Capture;
                in vec2 texCoord;
                out vec4 fragColor;
                void main(){
                    ivec2 p=ivec2(gl_FragCoord.xy);
                    ivec4 c=ivec4(texelFetch(Capture,p,0)*255.0+0.5);
                    int shade;
                    if(c.g==255)shade=3;
                    else if(c.g>0){
                        float water=min(float(c.g)/8.0,1.0)+float((p.x+p.y)&1)*0.15;
                        shade=water<0.3?2:water>0.7?0:1;
                    }else shade=clamp(c.b-1,1,3)-1;
                    fragColor=vec4(float((c.r<<2)|shade),float(c.a),0.0,255.0)/255.0;
                }
                """;
        String vertex = "#version 150\nout vec2 texCoord;void main(){texCoord=vec2(float(gl_VertexID&1),float(gl_VertexID>>1));gl_Position=vec4(texCoord*2.0-1.0,0,1);}";
        int program = glCreateProgram();
        int v = ProceduralGpuSpike.shader(GL_VERTEX_SHADER, vertex);
        int f = ProceduralGpuSpike.shader(GL_FRAGMENT_SHADER, fragment);
        glAttachShader(program, v);
        glAttachShader(program, f);
        glLinkProgram(program);
        if (glGetProgrami(program, GL_LINK_STATUS) == 0)throw new AssertionError(glGetProgramInfoLog(program));
        glDeleteShader(v);
        glDeleteShader(f);
        int texture = ProceduralGpuSpike.texture(edge, edge, null);
        int out = ProceduralGpuSpike.texture(edge, edge, null);
        int framebuffer = ProceduralGpuSpike.framebuffer(out, edge, edge);
        byte[] cpu = new byte[count * 3 / 2];
        byte[] gpu = new byte[cpu.length];
        long[] cpuTimes = new long[15];
        long[] gpuTimes = new long[15];
        var transfer = org.lwjgl.system.MemoryUtil.memAlloc(captured.length);
        try {
            for (int iteration = -5; iteration < cpuTimes.length; iteration++){
                long t = System.nanoTime();
                for (int i = 0; i < count; i++){
                    int at = i * 4;
                    int depth = captured[at + 1] & 255;
                    int shade;
                    if (depth == 255)shade = 3;
                    else if (depth > 0){
                        double water = Math.min(depth / 8.0, 1) + (((i % edge) + (i / edge)) & 1) * 0.15;
                        shade = water < 0.3 ? 2 : water > 0.7 ? 0 : 1;
                    } else shade = Math.max(1, Math.min(3, (captured[at + 2] & 255) - 1)) - 1;
                    cpu[i] = (byte)(((captured[at] & 255) << 2) | shade);
                    int light = captured[at + 3] & 15;
                    if ((i & 1) == 0)cpu[count + i / 2] = (byte)light;
                    else cpu[count + i / 2] |= (byte)(light << 4);
                }
                if (iteration >= 0)cpuTimes[iteration] = System.nanoTime() - t;
                t = System.nanoTime();
                transfer.clear();
                transfer.put(captured).flip();
                glBindTexture(GL_TEXTURE_2D, texture);
                glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, edge, edge, GL_RGBA, GL_UNSIGNED_BYTE, transfer);
                glUseProgram(program);
                ProceduralGpuSpike.bind(program, 0, "Capture", texture);
                glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
                byte[] rgba = ProceduralGpuSpike.read(edge, edge);
                for (int i = 0; i < count; i++){
                    gpu[i] = rgba[i * 4];
                    if ((i & 1) == 0)gpu[count + i / 2] = rgba[i * 4 + 1];
                    else gpu[count + i / 2] |= (byte)((rgba[i * 4 + 1] & 15) << 4);
                }
                if (iteration >= 0)gpuTimes[iteration] = System.nanoTime() - t;
                if (!Arrays.equals(cpu, gpu))throw new AssertionError("world packing parity");
            }
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(transfer);
            glDeleteFramebuffers(framebuffer);
            glDeleteTextures(new int[]{texture, out});
            glDeleteProgram(program);
        }
        Arrays.sort(cpuTimes);
        Arrays.sort(gpuTimes);
        System.out.printf("world resolved-column shading + packed light (512x512 synthetic): CPU %.3f ms, GPU upload/draw/readback %.3f ms; excludes actual world extraction%n",
                cpuTimes[7] / 1e6, gpuTimes[7] / 1e6);
    }

    private static void nonAffineRegression(HolderLookup.Provider registries) throws Exception {
        var settings = registries.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD).value();
        var noises = registries.lookupOrThrow(Registries.NOISE);
        var state = RandomState.create(settings, noises, 9876);
        var vanilla = BiomeCompilerFixture.compile(state.sampler(), 320, 0, new int[0], state.router().depth(), 63);
        assert vanilla.waterDepthGraph() == null : "Vanilla lost affine depth reuse";
        var biomes = registries.lookupOrThrow(Registries.BIOME);
        BiomeCompilerFixture.verifyPositionalLookup(state.sampler(), biomes.getOrThrow(Biomes.PLAINS), biomes.getOrThrow(Biomes.RIVER));

        var shifted = DensityFunctions.shiftedNoise2d(DensityFunctions.constant(.375), DensityFunctions.constant(-.25),
                1.1, noises.getOrThrow(Noises.SHIFT)).mapAll(new DensityFunction.Visitor() {
            @Override public DensityFunction apply(DensityFunction function) { return function; }
            @Override public DensityFunction.NoiseHolder visitNoise(DensityFunction.NoiseHolder holder) {
                return new DensityFunction.NoiseHolder(holder.noiseData(), state.getOrCreateNoise(Noises.SHIFT));
            }
        });
        var depth = DensityFunctions.add(shifted, DensityFunctions.yClampedGradient(63, 320, 0, .4)).clamp(-64, .8);
        var zero = DensityFunctions.constant(0);
        var sampler = new Climate.Sampler(zero, zero, zero, zero, depth, zero, List.of());
        var parameters = new Climate.ParameterList<>(List.of(
                Pair.of(Climate.parameters(0, 0, 0, 0, 0, 0, 0), Biomes.PLAINS),
                Pair.of(Climate.parameters(0, 0, 0, 0, 1.4f, 0, 0), Biomes.RIVER)));
        var tree = new Tree(parameters);
        int sampleY = 320;
        int seaLevel = 63;
        long zoom = BiomeManager.obfuscateSeed(9876);
        var model = BiomeCompilerFixture.compile(sampler, sampleY, zoom,
                tree.words.stream().mapToInt(Integer::intValue).toArray(), depth, seaLevel);
        assert model.waterDepthGraph() != null : "Clamped depth reused the affine shift";
        String climateSource = BiomeShaderSource.climate(model.graph());
        String resolveSource = BiomeShaderSource.resolve(model.waterDepthGraph());
        legacyShader("map_biome_block_water_regression", resolveSource, BiomeShaderSource.Stage.RESOLVE_WATER);
        int climate = productionProgram(climateSource, false, BiomeShaderSource.Stage.CLIMATE);
        int resolve = productionProgram(resolveSource, false, BiomeShaderSource.Stage.RESOLVE_WATER);
        int modernClimate = productionProgram(climateSource, true, BiomeShaderSource.Stage.CLIMATE);
        int modernResolve = productionProgram(resolveSource, true, BiomeShaderSource.Stage.RESOLVE_WATER);
        String depthProbe = resolveSource.substring(0, resolveSource.lastIndexOf("void main")) + """
                void main(){
                    world=ivec3(int(Grid.x)+int(gl_FragCoord.x),int(DepthParams.x),int(Grid.z)+int(gl_FragCoord.y));
                    int q=int(round(evaluateWaterDepth()*10000.0))+32768;
                    fragColor=vec4(float(q&255)/255.,float(q>>8)/255.,0.,1.);
                }
                """;
        int probe = productionProgram(depthProbe, false, BiomeShaderSource.Stage.RESOLVE_WATER);
        int noise = productionTable(Arrays.stream(model.noise()).boxed().toList());
        int treeTexture = productionTable(tree.words);
        int river = tree.ids.get(Biomes.RIVER);
        byte[] paletteBytes = new byte[256 * 128 * 4];
        paletteBytes[river * 4 + 1] = (byte) 255;
        int palette = ProceduralGpuSpike.texture(256, 128, paletteBytes);
        int[] chosen = new int[3];
        var manager = new BiomeManager((x, y, z) -> {
            chosen[0] = x;
            chosen[1] = y;
            chosen[2] = z;
            return biomes.getOrThrow(Biomes.PLAINS);
        }, zoom);
        int wet = 0;
        int dry = 0;
        int aquatic = 0;
        for (int x : new int[] {-29_999_904, -160, 29_999_840}) {
            int z = -x;
            var plan = BiomeShaderSource.plan(model, x >> 3, z >> 3, 8);
            int edge = plan.nativeEdge();
            int lower = ProceduralGpuSpike.texture(plan.quartEdge(), plan.quartEdge(), null);
            int upper = ProceduralGpuSpike.texture(plan.quartEdge(), plan.quartEdge(), null);
            int exact = ProceduralGpuSpike.texture(edge, edge, null);
            int[] climateTextures = {noise, treeTexture, palette};
            int[] resolveTextures = {lower, upper, noise, palette};
            productionPass(climate, lower, plan.quartEdge(), climateTextures, plan.low());
            productionPass(climate, upper, plan.quartEdge(), climateTextures, plan.high());
            byte[] ids = readPass(resolve, exact, edge, resolveTextures, plan.block());
            productionPass(modernClimate, lower, plan.quartEdge(), climateTextures, plan.low());
            productionPass(modernClimate, upper, plan.quartEdge(), climateTextures, plan.high());
            assert Arrays.equals(ids, readPass(modernResolve, exact, edge, resolveTextures, plan.block())) : "Legacy and modern block depth disagree";
            byte[] densities = readPass(probe, exact, edge, resolveTextures, plan.block());
            for (int dz = 0; dz < edge; dz++) {
                for (int dx = 0; dx < edge; dx++) {
                    int bx = x + dx;
                    int bz = z + dz;
                    int at = (dz * edge + dx) * 4;
                    double expectedDepth = depth.compute(new DensityFunction.SinglePointContext(bx, seaLevel, bz));
                    int quantized = packedId(densities, at) - 32768;
                    assert Math.abs(quantized - Math.round(expectedDepth * 10000)) <= 1 : "Far shifted noise precision at " + bx + "," + bz;
                    manager.getBiome(new BlockPos(bx, sampleY, bz));
                    var target = sampler.sample(chosen[0], chosen[1], chosen[2]);
                    int id = tree.ids.get(parameters.findValue(target));
                    boolean submerged = expectedDepth < BiomeRaster.SUBMERGED_DEPTH_THRESHOLD && id != river;
                    assert packedId(ids, at) == (submerged ? id | 32768 : id) : "Non-affine biome/water parity at " + bx + "," + bz;
                    if (id == river) aquatic++;
                    else if (submerged) wet++;
                    else dry++;
                }
            }
            glDeleteTextures(new int[] {lower, upper, exact});
        }
        assert wet > 0 && dry > 0 && aquatic > 0 : "Missing water classification cases";
        glDeleteTextures(new int[] {noise, treeTexture, palette});
        glDeleteProgram(climate);
        glDeleteProgram(resolve);
        glDeleteProgram(modernClimate);
        glDeleteProgram(modernResolve);
        glDeleteProgram(probe);
        System.out.println("Clamped depth and xz_scale 1.1: parity at 12,288 near/far block columns, including odd coordinates");
    }

    private static byte[] readPass(int program, int target, int edge, int[] sources, float... values) {
        productionPass(program, target, edge, sources, values);
        int fb = ProceduralGpuSpike.framebuffer(target, edge, edge);
        byte[] data = ProceduralGpuSpike.read(edge, edge);
        glDeleteFramebuffers(fb);
        return data;
    }

    private static int packedId(byte[] pixels, int at) {
        return (pixels[at] & 255) | (pixels[at + 1] & 255) << 8;
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registries = VanillaRegistries.createLookup();
        var presets = MultiNoiseBiomeSourceParameterList.knownPresets();
        var overworld = presets.get(MultiNoiseBiomeSourceParameterList.Preset.OVERWORLD);
        var nether = presets.get(MultiNoiseBiomeSourceParameterList.Preset.NETHER);
        if (!glfwInit()) throw new AssertionError("GLFW");
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        long window = glfwCreateWindow(64, 64, "Production GPU biome regression", 0, 0);
        if (window == 0) throw new AssertionError("OpenGL context");
        glfwMakeContextCurrent(window);
        org.lwjgl.opengl.GL.createCapabilities();
        RenderSystem.initRenderThread();
        glBindVertexArray(glGenVertexArrays());
        glDisable(GL_DITHER);
        System.out.println("GPU: " + glGetString(GL_RENDERER) + ", " + glGetString(GL_VERSION));
        try {
            nonAffineRegression(registries);
            net.rasanovum.cartography.client.gui.FramebufferRegression.verify();
            worldPackingComparison();
            productionRegression(
                    registries,
                    "Overworld",
                    NoiseGeneratorSettings.OVERWORLD,
                    overworld,
                    123456789L,
                    320,
                    true,
                    new int[] {1, 2, 4},
                    UnaryOperator.identity(),
                    false);
            productionRegression(registries, "Aligned 512", NoiseGeneratorSettings.OVERWORLD, overworld, 123456789L, 320, true,
                    new int[]{1}, UnaryOperator.identity(), false);
            productionRegression(
                    registries,
                    "Large Biomes",
                    NoiseGeneratorSettings.LARGE_BIOMES,
                    overworld,
                    -9876543210L,
                    80,
                    true,
                    new int[] {1},
                    UnaryOperator.identity(),
                    false);
            productionRegression(
                    registries,
                    "Nether",
                    NoiseGeneratorSettings.NETHER,
                    nether,
                    42L,
                    64,
                    false,
                    new int[] {1},
                    UnaryOperator.identity(),
                    false);
            productionRegression(
                    registries,
                    "Custom data",
                    NoiseGeneratorSettings.OVERWORLD,
                    overworld,
                    123456789L,
                    91,
                    true,
                    new int[] {1},
                    old -> new Climate.Sampler(
                            DensityFunctions.add(old.temperature(), DensityFunctions.constant(.125)),
                            old.humidity(),
                            old.continentalness(),
                            DensityFunctions.mul(old.erosion(), DensityFunctions.constant(.7)),
                            old.depth(),
                            old.weirdness(),
                            old.spawnTarget()),
                    true);
            var settings = registries
                    .lookupOrThrow(Registries.NOISE_SETTINGS)
                    .getOrThrow(NoiseGeneratorSettings.OVERWORLD)
                    .value();
            var noises = registries.lookupOrThrow(Registries.NOISE);
            var first = RandomState.create(settings, noises, 1);
            var second = RandomState.create(settings, noises, 2);
            var a = new ClimateCompiler();
            var b = new ClimateCompiler();
            if (!a.emit(climateRoots(first.sampler())).equals(b.emit(climateRoots(second.sampler())))
                    || a.noiseWords.equals(b.noiseWords)) throw new AssertionError("Seed-independent graph");
            try {
                new ClimateCompiler().density(first.router().finalDensity());
                throw new AssertionError("Unsupported graph accepted");
            } catch (UnsupportedOperationException expected) {
                System.out.println("Unsupported graph rejected: " + expected.getMessage());
            }
            System.out.println("Production biome GPU regression passed");
        } finally {
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }
}
