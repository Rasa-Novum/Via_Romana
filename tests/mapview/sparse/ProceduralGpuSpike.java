import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;

final class ProceduralGpuSpike {
    static final int ORIGIN = -29_999_872;
    static final int EDGE = 262;
    static final String[] NAMES = { "TerrainParams", "PlaneGrid", "ScopeBounds", "PlaneUnits", "AreaBounds",
            "RevealParams", "WeatherParams", "CloudColorParams", "SunsetColorParams", "CameraParams", "SunParams" };

    static int texture(int w, int h, byte[] data) {
        int id = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, id);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        ByteBuffer bytes = data == null ? null : ByteBuffer.allocateDirect(data.length).put(data).flip();
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, bytes);
        return id;
    }

    static void bind(int shader, int unit, String name, int texture) {
        glActiveTexture(GL_TEXTURE0 + unit);
        glBindTexture(GL_TEXTURE_2D, texture);
        glUniform1i(glGetUniformLocation(shader, name), unit);
    }

    static int shader(int type, String source) {
        int shader = glCreateShader(type);
        glShaderSource(shader, source);
        glCompileShader(shader);
        if (glGetShaderi(shader, GL_COMPILE_STATUS) == 0) throw new AssertionError(glGetShaderInfoLog(shader));
        return shader;
    }

    static int program(Path folder, String name) throws Exception {
        int v = shader(GL_VERTEX_SHADER, Files.readString(folder.resolve("screen.vert")));
        int f = shader(GL_FRAGMENT_SHADER, Files.readString(folder.resolve(name + ".frag")));
        int p = glCreateProgram();
        glAttachShader(p, v);
        glAttachShader(p, f);
        glLinkProgram(p);
        if (glGetProgrami(p, GL_LINK_STATUS) == 0) throw new AssertionError(glGetProgramInfoLog(p));
        glDeleteShader(v);
        glDeleteShader(f);
        return p;
    }

    static int framebuffer(int texture, int w, int h) {
        int fbo = glGenFramebuffers();
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) throw new AssertionError("FBO");
        glViewport(0, 0, w, h);
        return fbo;
    }

    static int[] inputs() {
        byte[] nativeData = new byte[64 * 64 * 4];
        for (int z = 0; z < 64; z++) {
            for (int x = 0; x < 64; x++) {
                int i = (z * 64 + x) * 4;
                int shore = 22 + (int) (4 * Math.sin(z * 0.4));
                int id = x < shore ? 3 : z < 23 ? 1 : 2;
                nativeData[i] = (byte) id;
                nativeData[i + 2] = (byte) (id == 3 ? Math.min(8, Math.max(1, shore - x)) : 0);
                nativeData[i + 3] = (byte) (id == 3 ? 255 : 0);
            }
        }
        byte[] biome = new byte[256 * 128 * 4];
        biome[4] = 41;
        biome[6] = 1;
        biome[8] = 53;
        biome[10] = 2;
        biome[12] = 49;
        biome[13] = 1;
        byte[] swatch = new byte[64 * 32 * 4];
        var random = new Random(1234);
        for (int z = 0; z < 32; z++) {
            for (int x = 0; x < 64; x++) {
                int i = (z * 64 + x) * 4;
                int ground = x < 32 ? 41 : 53;
                swatch[i] = (byte) (random.nextInt(5) == 0 ? 21 : ground);
                swatch[i + 1] = (byte) (swatch[i] == 21 ? 255 : 0);
            }
        }
        byte[] world = new byte[EDGE * EDGE * 4];
        for (int z = 0; z < EDGE; z++) {
            for (int x = 0; x < EDGE; x++) {
                int i = (z * EDGE + x) * 4;
                world[i] = (byte) (x < 110 ? 41 : 49);
                world[i + 1] = (byte) 255;
                world[i + 2] = (byte) 12;
                world[i + 3] = (byte) (x < 60 ? 0 : x < 150 ? 128 : 255);
            }
        }
        byte[] palette = new byte[256 * 4];
        for (int id = 0; id < 256; id++) {
            palette[id * 4] = (byte) (id * 7 + 31);
            palette[id * 4 + 1] = (byte) (id * 11 + 30);
            palette[id * 4 + 2] = (byte) (id * 13 + 38);
            palette[id * 4 + 3] = (byte) 255;
        }
        byte[] clouds = new byte[128 * 128 * 4];
        for (int i = 0; i < clouds.length; i += 4) clouds[i] = (byte) (160 + random.nextInt(96));
        byte[] sky = new byte[16 * 16 * 4];
        Arrays.fill(sky, (byte) 255);
        return new int[]{ texture(64, 64, nativeData), texture(256, 128, biome), texture(64, 32, swatch),
                texture(EDGE, EDGE, world), texture(256, 1, palette), texture(128, 128, clouds),
                texture(1, 1, new byte[4]), texture(16, 16, sky) };
    }

    static void uniforms(int shader, int[] images, int baked, int w, int h, float scale, boolean clouds) {
        glUseProgram(shader);
        bind(shader, 0, "Sampler0", baked);
        bind(shader, 1, "Sampler1", images[6]);
        bind(shader, 2, "Sampler2", images[4]);
        bind(shader, 3, "Sampler3", images[5]);
        bind(shader, 4, "Sampler4", images[6]);
        bind(shader, 5, "Sampler5", images[3]);
        bind(shader, 6, "Sampler6", images[6]);
        bind(shader, 7, "Sampler7", images[7]);
        for (int i = 0; i < 3; i++) bind(shader, 8 + i, "Native" + i, images[i]);
        glUniform4f(glGetUniformLocation(shader, "SourceBounds"), (ORIGIN >> 3) - 8, (ORIGIN >> 3) - 8, 2, 0);
        glUniform2i(glGetUniformLocation(shader, "TileOrigin"), ORIGIN, ORIGIN);
        glUniform2f(glGetUniformLocation(shader, "AtlasSpan"), w / scale, h / scale);
        float[] values = { 1, 0, 13, 0, 0, 0, w, h, ORIGIN, ORIGIN, 256, 256, scale, clouds ? 0.9f : 0, 0, 0,
                0, 0, 256, 256, 40, 0, 0, 0, 0.1f, 0, 13, 1, .95f, .96f, 1, 1, 0, 0, 0, 0,
                ORIGIN + 128, ORIGIN + 128, 0, 0, 0.6f, 0.8f, 0.6f, 0.9f };
        for (int i = 0; i < NAMES.length; i++) {
            glUniform4fv(glGetUniformLocation(shader, NAMES[i]), Arrays.copyOfRange(values, i * 4, i * 4 + 4));
        }
    }

    static double measure(int draws) {
        return measure(draws, ignored -> glDrawArrays(GL_TRIANGLE_STRIP, 0, 4));
    }

    static double measure(int draws, java.util.function.IntConsumer draw) {
        int[] queries = new int[draws];
        draw.accept(0);
        for (int i = 0; i < draws; i++) {
            queries[i] = glGenQueries();
            glBeginQuery(GL_TIME_ELAPSED, queries[i]);
            draw.accept(i);
            glEndQuery(GL_TIME_ELAPSED);
        }
        glFlush();
        long[] times = new long[draws];
        for (int i = 0; i < draws; i++) {
            times[i] = glGetQueryObjectui64(queries[i], GL_QUERY_RESULT);
            glDeleteQueries(queries[i]);
        }
        Arrays.sort(times);
        return times[draws / 2] / 1e6;
    }

    static byte[] read(int w, int h) {
        ByteBuffer buf = ByteBuffer.allocateDirect(w * h * 4);
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        byte[] result = new byte[buf.remaining()];
        buf.get(result);
        return result;
    }

    public static void main(String[] args) throws Exception {
        if (!glfwInit()) throw new AssertionError("GLFW");
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        long window = glfwCreateWindow(32, 32, "Sparse GPU spike", 0, 0);
        if (window == 0) throw new AssertionError("GL context");
        glfwMakeContextCurrent(window);
        org.lwjgl.opengl.GL.createCapabilities();
        System.out.println("GPU: " + glGetString(GL_RENDERER));
        try {
            glBindVertexArray(glGenVertexArrays());
            glDisable(GL_BLEND);
            glDisable(GL_DITHER);
            Path folder = Path.of(args[0]);
            int bake = program(folder, "bake");
            int cached = program(folder, "cached");
            int direct = program(folder, "direct");
            int[] images = inputs();
            int baked = texture(EDGE, EDGE, null);
            int fbo = framebuffer(baked, EDGE, EDGE);
            glUseProgram(bake);
            for (int i = 0; i < 3; i++) bind(bake, i, "Sampler" + i, images[i]);
            glUniform4f(glGetUniformLocation(bake, "SourceBounds"), (ORIGIN >> 3) - 8, (ORIGIN >> 3) - 8, 2, 0);
            glUniform4f(glGetUniformLocation(bake, "TileParams"), ORIGIN, ORIGIN, 1, EDGE);
            System.out.printf(Locale.ROOT, "bake262 GPU median %.3f ms%n", measure(12));
            glDeleteFramebuffers(fbo);
            for (float scale : new float[]{ 1, 1.37f, 4.25f, 7.5f }) {
                int width = (int) (256 * scale);
                int height = Math.min(width, 1080);
                for (boolean clouds : new boolean[]{ false, true }) {
                    glActiveTexture(GL_TEXTURE0 + 12);
                    int output = texture(width, height, null);
                    fbo = framebuffer(output, width, height);
                    uniforms(cached, images, baked, width, height, scale, clouds);
                    double cachedMs = measure(14);
                    byte[] a = read(width, height);
                    uniforms(direct, images, baked, width, height, scale, clouds);
                    double directMs = measure(14);
                    byte[] b = read(width, height);
                    int different = 0, max = 0, covered = 0;
                    for (int i = 0; i < a.length; i++) {
                        int delta = Math.abs((a[i] & 255) - (b[i] & 255));
                        if (delta > 1) different++;
                        max = Math.max(max, delta);
                        if (i % 4 == 3 && (b[i] & 255) > 0) covered++;
                    }
                    System.out.printf(Locale.ROOT,
                            "%dx%d scale=%.2f clouds=%s cached=%.3fms direct=%.3fms diff>1=%d max=%d covered=%d%n",
                            width, height, scale, clouds, cachedMs, directMs, different, max, covered);
                    if (covered != width * height) throw new AssertionError("Known coverage");
                    if (different != 0) throw new AssertionError("Direct and cached sampling mismatch");
                    glDeleteFramebuffers(fbo);
                    glDeleteTextures(output);
                }
            }
            if (glGetError() != GL_NO_ERROR) throw new AssertionError("GL error");
        } finally {
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }
}
