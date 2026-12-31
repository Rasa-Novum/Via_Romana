import net.rasanovum.cartography.map.terrain.TerrainPyramid;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;

/** Real GPU proof of the proposed upload-boundary coverage and clipped parent/child selection. */
final class SparsePartitionGpuSpike {
    static final String VERT = """
            #version 150
            uniform vec4 Rect;
            uniform vec4 UV;
            out vec2 tileUV;
            out vec2 worldUV;
            void main() {
                vec2 p = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
                worldUV = mix(Rect.xy, Rect.zw, p);
                tileUV = mix(UV.xy, UV.zw, p);
                gl_Position = vec4(worldUV * 2.0 - 1.0,0,1);
            }
            """;
    static final String FRAG = """
            #version 150
            uniform sampler2D Approx;
            uniform sampler2D Resolved;
            uniform sampler2D Fields;
            uniform sampler2D Water;
            uniform float Reveal;
            uniform int Probe;
            in vec2 tileUV;
            in vec2 worldUV;
            out vec4 fragColor;
            void main() {
                vec4 a = texture(Approx, tileUV);
                vec4 b = texture(Resolved, tileUV);
                float known = mix(a.a, b.a, Reveal);
                vec3 color = known > 0.0 ? mix(a.rgb*a.a,b.rgb*b.a,Reveal)/known : vec3(0);
                vec4 fields = texture(Fields,tileUV);
                float light = fields.b * fields.a * Reveal;
                float water = texture(Water,worldUV).r;
                // For this offscreen probe, output exact presentation channels instead of atmospheric colour.
                if (Probe == 1) color = vec3(water,light,0);
                // Additive alpha at 1/4 scale detects overlap without clipping at 1.0.
                fragColor = vec4(color * known, known * 0.25);
            }
            """;

    static int program() {
        int vert = ProceduralGpuSpike.shader(GL_VERTEX_SHADER, VERT),
                frag = ProceduralGpuSpike.shader(GL_FRAGMENT_SHADER, FRAG);
        int p = glCreateProgram();
        glAttachShader(p, vert);
        glAttachShader(p, frag);
        glLinkProgram(p);
        if (glGetProgrami(p, GL_LINK_STATUS) == 0) throw new AssertionError(glGetProgramInfoLog(p));
        return p;
    }

    static int[] upload(TerrainTextureSpike.Tile data) {
        return new int[]{ ProceduralGpuSpike.texture(256, 256, data.biome()),
                ProceduralGpuSpike.texture(256, 256, data.resolved()),
                ProceduralGpuSpike.texture(256, 256, data.fields()) };
    }

    static void slice(int program, int[] data, float[] rect, float[] uv) {
        for (int i = 0; i < 3; i++)
            ProceduralGpuSpike.bind(program, i,
                    new String[]{ "Approx", "Resolved", "Fields" }[i], data[i]);
        glUniform4fv(glGetUniformLocation(program, "Rect"), rect);
        glUniform4fv(glGetUniformLocation(program, "UV"), uv);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    static void frame(int p, int[] coarse, int[] fine, boolean refined, float reveal, int probe) {
        glClearColor(0, 0, 0, 0);
        glClear(GL_COLOR_BUFFER_BIT);
        glUseProgram(p);
        glUniform1f(glGetUniformLocation(p, "Reveal"), reveal);
        glUniform1i(glGetUniformLocation(p, "Probe"), probe);
        if (!refined) {
            slice(p, coarse, new float[]{ 0, 0, 1, 1 }, new float[]{ 0, 0, 1, 1 });
            return;
        }
        for (int q = 0; q < 4; q++) {
            float x = (q & 1) * .5f, z = (q >>> 1) * .5f;
            float[] rect = { x, z, x + .5f, z + .5f };
            slice(p, q == 0 ? fine : coarse, rect, q == 0 ? new float[]{ 0, 0, 1, 1 } : rect);
        }
    }

    static int byteAt(byte[] pixels, int x, int z, int channel) { return pixels[(z * 512 + x) * 4 + channel] & 255; }

    public static void main(String[] args) {
        var tree = new TerrainPyramid.Pyramid(9, 26);
        var black = TerrainPyramid.Sum.sample(new TerrainPyramid.Sample(0, false, 0), 512 * 512, false);
        var observed = TerrainPyramid.Sum.sample(new TerrainPyramid.Sample(0x0044dd, true, 15), 512 * 512, true);
        // Dense lands at this floor, including completely black known color and partial observation.
        var ordinary = new TerrainPyramid.Cell(black, observed);
        var fallback = new TerrainPyramid.Cell(black, black);
        for (int z = 0; z < 512; z++) {
            for (int x = 0; x < 512; x++) {
                var cell = x < 256 && z < 256 ? ordinary : fallback;
                tree.set(new TerrainPyramid.Key(x, z, 9), cell);
            }
        }
        // Explicit unknown hole on the coarse grid; it is not a black pixel.
        for (int z = 400; z < 404; z++) for (int x = 400; x < 404; x++) {
            tree.set(new TerrainPyramid.Key(x, z, 9), TerrainPyramid.Cell.EMPTY);
        }
        var coarseTile = TerrainTextureSpike.tile(tree, 0, 0, 10);
        var fineTile = TerrainTextureSpike.tile(tree, 0, 0, 9);
        if (!glfwInit()) throw new AssertionError("GLFW");
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        long window = glfwCreateWindow(32, 32, "Sparse partition", 0, 0);
        if (window == 0) throw new AssertionError("GL context");
        glfwMakeContextCurrent(window);
        org.lwjgl.opengl.GL.createCapabilities();
        try {
            glBindVertexArray(glGenVertexArrays());
            int p = program(), output = ProceduralGpuSpike.texture(512, 512, null);
            int fbo = ProceduralGpuSpike.framebuffer(output, 512, 512);
            int[] coarse = upload(coarseTile), fine = upload(fineTile);
            byte[] waterBytes = new byte[16 * 16 * 4];
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) waterBytes[(z * 16 + x) * 4] = (byte) (x * 17);
            int water = ProceduralGpuSpike.texture(16, 16, waterBytes);
            glUseProgram(p);
            ProceduralGpuSpike.bind(p, 3, "Water", water);
            glEnable(GL_BLEND);
            glBlendFunc(GL_ONE, GL_ONE);
            glDisable(GL_DITHER);
            frame(p, coarse, fine, false, 1, 0);
            byte[] before = ProceduralGpuSpike.read(512, 512);
            frame(p, coarse, fine, true, 1, 0);
            byte[] after = ProceduralGpuSpike.read(512, 512);
            if (!Arrays.equals(before, after)) throw new AssertionError("Clipped refinement changed uniform terrain");
            for (int z = 0; z < 512; z++) for (int x = 0; x < 512; x++) {
                boolean unknown = x >= 400 && x < 404 && z >= 400 && z < 404;
                int alpha = byteAt(after, x, z, 3);
                if (alpha != (unknown ? 0 : 64)) throw new AssertionError("Coverage overlap/gap " + x + "," + z + " " + alpha);
            }
            frame(p, coarse, fine, true, 0, 0);
            byte[] scoped = ProceduralGpuSpike.read(512, 512);
            if (byteAt(scoped, 64, 64, 2) != 0 || byteAt(scoped, 64, 64, 3) != 64) throw new AssertionError("Black approximate reveal");
            frame(p, coarse, fine, false, 1, 1);
            before = ProceduralGpuSpike.read(512, 512);
            frame(p, coarse, fine, true, 1, 1);
            after = ProceduralGpuSpike.read(512, 512);
            if (!Arrays.equals(before, after)) throw new AssertionError("Water/light changed with LOD");
            if (byteAt(after, 64, 64, 1) != 255 || byteAt(after, 300, 64, 1) != 0) throw new AssertionError("Coarse block light");
            System.out.println(
                    "Real GPU partition: disjoint parent/child, black coverage, scoped reveal, constant world water, coarse light passed.");
            glDeleteFramebuffers(fbo);
        } finally {
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }
}
