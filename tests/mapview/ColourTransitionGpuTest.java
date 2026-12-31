import java.nio.file.Path;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33.*;

/** Runs the production terrainAt GLSL with synthetic source colors and transition metadata. */
public final class ColourTransitionGpuTest {
    private static final int WIDTH = 7;
    private static final int HEIGHT = 5;
    private static final int LAND = 0x80a020;
    private static final int WORLD_LAND = 0x206010;
    private static final int WATER = 0x3030b4;

    private static byte[] rgba(int... values) {
        byte[] data = new byte[values.length * 4];
        for (int i = 0; i < values.length; i++) {
            for (int c = 0; c < 4; c++) data[i * 4 + c] = (byte) (values[i] >>> (24 - 8 * c));
        }
        return data;
    }

    private static int texture(int... row) {
        int[] values = new int[WIDTH * HEIGHT];
        for (int y = 0; y < HEIGHT; y++) System.arraycopy(row, 0, values, y * WIDTH, WIDTH);
        return ProceduralGpuSpike.texture(WIDTH, HEIGHT, rgba(values));
    }

    private static int pixel(byte[] data, int x, int y) {
        int i = 4 * (y * WIDTH + x);
        return (data[i] & 255) << 16 | (data[i + 1] & 255) << 8 | data[i + 2] & 255;
    }

    private static void check(byte[] data, int x, int y, int expected) {
        int actual = pixel(data, x, y);
        if (actual != expected) throw new AssertionError(String.format("(%d,%d) %06x != %06x", x, y, actual, expected));
    }

    private static void pageLookup(Path folder) throws Exception {
        int program = ProceduralGpuSpike.program(folder, "page_probe");
        int[] table = new int[256];
        table[0] = 0x01000902; // negative root: slot 0, level 9
        table[1] = 0x04000001; // four consecutive children at indices 4-7
        table[2] = 0; // no authorized page in this quadrant
        table[3] = 0x02008002; // observed root
        table[6] = 0x03000602; // queried child of (+x, -z) root
        int pages = ProceduralGpuSpike.texture(256, 1, rgba(table));
        int out = ProceduralGpuSpike.texture(4, 1, null);
        ProceduralGpuSpike.framebuffer(out, 4, 1);
        glUseProgram(program);
        glUniform4f(glGetUniformLocation(program, "CameraParams"), 0, 0, 1, 0);
        ProceduralGpuSpike.bind(program, 8, "Sampler8", pages);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        byte[] data = ProceduralGpuSpike.read(4, 1);
        if ((data[0] & 255) != 1 || (data[2] & 255) != 9 || (data[4] & 255) != 3 || (data[6] & 255) != 6
                || (data[11] & 255) != 0 || (data[12] & 255) != 2 || (data[14] & 255) != 128) {
            throw new AssertionError("GPU page lookup failed at signed root or branch boundary");
        }
        System.out.println("Production GPU page table: signed roots, child addressing, world coverage flag, and missing coverage passed");
    }

    public static void main(String[] args) throws Exception {
        if (!glfwInit()) throw new AssertionError("GLFW");
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        long window = glfwCreateWindow(32, 32, "Colour transition", 0, 0);
        if (window == 0) throw new AssertionError("GL context");
        glfwMakeContextCurrent(window);
        org.lwjgl.opengl.GL.createCapabilities();
        try {
            glBindVertexArray(glGenVertexArrays());
            int p = ProceduralGpuSpike.program(Path.of(args[0]), "probe");
            int out = ProceduralGpuSpike.texture(WIDTH, HEIGHT, null);
            ProceduralGpuSpike.framebuffer(out, WIDTH, HEIGHT);
            int a = LAND << 8 | 255;
            int b = WORLD_LAND << 8 | 255;
            int w = WATER << 8 | 255;
            int biome = texture(a, a, a, w, a, 0, w);
            int observed = texture(b, b, w, b, b, 0, b);
            // The transition texture supplies reveal in red. Row 2 is just below the 128/255 cut.
            int[] modes = { 0, 0x800000, 0xfdff00, 0xfe00ff, 0x800000, 0, 0xff00ff };
            int[] values = new int[WIDTH * HEIGHT];
            for (int y = 0; y < HEIGHT; y++) {
                for (int x = 0; x < WIDTH; x++) {
                    int reveal = x == 4 ? 0 : y * 255 / (HEIGHT - 1);
                    values[y * WIDTH + x] = (reveal << 24) | modes[x];
                }
            }
            int transition = ProceduralGpuSpike.texture(WIDTH, HEIGHT, rgba(values));
            glUseProgram(p);
            ProceduralGpuSpike.bind(p, 0, "Sampler0", observed);
            ProceduralGpuSpike.bind(p, 5, "Sampler5", biome);
            ProceduralGpuSpike.bind(p, 6, "Sampler6", transition);
            glDisable(GL_DITHER);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            byte[] pixels = ProceduralGpuSpike.read(WIDTH, HEIGHT);
            check(pixels, 0, 2, 0x508018); // matching family: interpolate shades
            check(pixels, 1, 1, LAND);
            check(pixels, 1, 2, LAND); // organic threshold is 128/255
            check(pixels, 1, 3, WORLD_LAND);
            check(pixels, 2, 1, LAND);
            check(pixels, 2, 3, WATER);
            check(pixels, 3, 1, WATER);
            check(pixels, 3, 3, WORLD_LAND);
            check(pixels, 4, 4, LAND); // world coverage feather gates even full reveal
            check(pixels, 6, 2, 0x4040ff); // old shallow checker on mismatched deep biome water
            check(pixels, 6, 0, WATER);
            check(pixels, 6, 4, WORLD_LAND);
            if ((pixels[(2 * WIDTH + 5) * 4 + 3] & 255) != 0) throw new AssertionError("Unknown terrain became known");
            pageLookup(Path.of(args[0]));
            System.out.println(
                    "Production GPU selection: matching shade, binary color cut, both shoreline directions, feather, shallow checker, unknown coverage passed");
        } finally {
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }
}
