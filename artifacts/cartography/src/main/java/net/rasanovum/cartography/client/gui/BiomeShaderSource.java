package net.rasanovum.cartography.client.gui;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import net.rasanovum.cartography.map.BiomeRaster;
import net.rasanovum.cartography.map.biome.BiomeModel;

public final class BiomeShaderSource {
    private BiomeShaderSource() {}

    private static String resource(String name) throws IOException {
        try (InputStream input = BiomeShaderSource.class.getResourceAsStream("/assets/cartography/shaders/core/" + name + ".glsl")) {
            if (input == null) throw new IOException("Missing biome shader " + name);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    public static final String[] UNIFORMS = { "Grid", "DepthParams", "QuartOrigin", "ZoomParts" };
    public enum Stage {
        CLIMATE(3, 2), RESOLVE(2, 4), RESOLVE_WATER(4, 4);
        final int samplerCount;
        final int uniformCount;
        Stage(int samplerCount, int uniformCount) {
            this.samplerCount = samplerCount;
            this.uniformCount = uniformCount;
        }
        public String[] samplers() {
            String[] names = new String[samplerCount];
            for (int i = 0; i < names.length; i++) names[i] = "Sampler" + i;
            return names;
        }
    }

    public static String vertex(String version) {
        return version
                + "\nin vec3 Position;\nin vec2 UV0;\nout vec2 texCoord;\nvoid main(){gl_Position=vec4(Position,1.0);texCoord=UV0;}\n";
    }

    public static String fragment(String version, String body, boolean modern, Stage stage) {
        StringBuilder source = new StringBuilder(version).append("\nin vec2 texCoord;\nout vec4 fragColor;\n");
        for (String sampler : stage.samplers())
            source.append("uniform sampler2D ").append(sampler).append(";\n");
        if (modern) source.append("layout(std140) uniform MapUniforms {\n");
        for (String uniform : UNIFORMS)
            source.append(modern ? "vec4 " : "uniform vec4 ").append(uniform).append(";\n");
        if (modern) source.append("};\n");
        source.append("uvec2 zoomSeed;\n");
        source.append("#define SUBMERGED_DEPTH_THRESHOLD (").append(BiomeRaster.SUBMERGED_DEPTH_THRESHOLD).append(")\n");
        return source.append(body).toString();
    }

    public static Map<String, String> legacyFiles(String name, String body, Stage stage) {
        String[] samplers = stage.samplers();
        StringBuilder json = new StringBuilder(
                "{\"vertex\":\"" + name + "\",\"fragment\":\"" + name + "\",\"attributes\":[\"Position\",\"UV0\"],\"samplers\":[");
        for (int i = 0; i < samplers.length; i++) {
            if (i != 0) json.append(',');
            json.append("{\"name\":\"").append(samplers[i]).append("\"}");
        }
        json.append("],\"uniforms\":[");
        for (int i = 0; i < stage.uniformCount; i++) {
            if (i != 0) json.append(',');
            json.append("{\"name\":\"").append(UNIFORMS[i]).append("\",\"type\":\"float\",\"count\":4,\"values\":[0,0,0,0]}");
        }
        json.append("]}");
        String base = "shaders/core/" + name;
        return Map.of(base + ".json", json.toString(), base + ".vsh", vertex("#version 150"), base + ".fsh",
                fragment("#version 150", body, false, stage));
    }

    private static String density(String graph, String noiseSampler) throws IOException {
        return "#define BIOME_NOISE " + noiseSampler + "\n" + resource("map_biome_density") + '\n'
                + graph.replace("dvec3", "vec3")
                        .replaceAll("\\bdouble\\b", "float")
                        .replaceAll("(?<=\\d)lf\\b", "");
    }

    public static String climate(String graph) throws IOException {
        return resource("map_biome_climate")
                .replace("// BIOME_DENSITY", density(graph, "Sampler0"))
                .replace("// BIOME_INTEGER", resource("map_biome_integer"));
    }

    public static String resolve(String waterDepthGraph) throws IOException {
        String depth = waterDepthGraph == null ? "" : "#define BLOCK_WATER_DEPTH\n" + density(waterDepthGraph, "Sampler2");
        return resource("map_biome_resolve")
                .replace("// BIOME_WATER_DEPTH", depth)
                .replace("// BIOME_INTEGER", resource("map_biome_integer"))
                .replace("// BIOME_ZOOM", resource("map_biome_zoom"));
    }
    public record RasterPlan(int nativeEdge, int quartEdge, float[] low, float[] high, float[] block) {}

    public static RasterPlan plan(BiomeModel model, int sampleX, int sampleZ, int sampleEdge) {
        int edge = sampleEdge * 8;
        int x = sampleX * 8;
        int z = sampleZ * 8;
        int qx = (x - 2) >> 2;
        int qz = (z - 2) >> 2;
        int qy = model.quartY();
        int quartEdge = Math.max(((x + edge - 3) >> 2) - qx, ((z + edge - 3) >> 2) - qz) + 2;
        long seed = model.zoomSeed();
        boolean affineWater = model.water() && model.waterDepthGraph() == null;
        float[] low = { qx, qy, qz, quartEdge, model.lowDepthShift(), affineWater ? 1 : 0, model.nodes(), 0, 0, 0, 0, 0, 0, 0, 0, 0 };
        float[] high = low.clone();
        high[1]++;
        high[4] = model.highDepthShift();
        float[] block = { x, 1, z, edge, model.seaLevel(), model.sampleY(), sampleX, sampleZ, qx, qy, qz, 0,
                (float) (seed & 65535), (float) (seed >>> 16 & 65535), (float) (seed >>> 32 & 65535), (float) (seed >>> 48 & 65535) };
        return new RasterPlan(edge, quartEdge, low, high, block);
    }
}
