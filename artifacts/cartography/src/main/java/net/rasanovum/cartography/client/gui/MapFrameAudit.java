package net.rasanovum.cartography.client.gui;

//? if <26.1 {
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
//?}
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;

/** Enable GL timestamp queries with -Dcartography.profile=true. */
final class MapFrameAudit implements AutoCloseable {
    static final boolean ENABLED = Boolean.getBoolean("cartography.profile")
            || java.nio.file.Files.exists(java.nio.file.Path.of("map_frame_audit.flag"));
    private static final Logger LOGGER = LoggerFactory.getLogger("MapFrameAudit");

    static final int P_START = 0;
    static final int P_BINDINGS = 1;
    static final int P_PARCHMENT = 2;
    static final int P_PREPARE = 3;
    static final int P_OFFSCREEN_IN = 4;
    static final int P_COMPOSE = 5;
    static final int P_OVERLAY_CLEAR = 6;
    static final int P_OVERLAY_DRAW = 7;
    static final int P_OFFSCREEN_OUT = 8;
    static final int P_BLIT = 9;
    static final int P_END = 10;

    private static final String[] NAMES = {
            "bindings", "parchment", "prepare", "offscreenIn", "compose",
            "overlayClear", "overlayDraw", "offscreenOut", "blit", "teardown"
    };
    private static final int SPANS = NAMES.length;
    private static final int RING = 4;
    private static final int REPORT_INTERVAL = 240;

    private final long[] cpuMarks = ENABLED ? new long[SPANS + 1] : null;
    private final long[] cpuSum = ENABLED ? new long[SPANS] : null;
    private final long[] gpuSum = ENABLED ? new long[SPANS] : null;
    private final long[] frameTimes = ENABLED ? new long[REPORT_INTERVAL] : null;
    private final long[] mapCpuTimes = ENABLED ? new long[REPORT_INTERVAL] : null;
    private final long[] mapGpuTimes = ENABLED ? new long[REPORT_INTERVAL] : null;
    private final boolean[] slotPending = ENABLED ? new boolean[RING] : null;
    private int cpuCount;
    private int gpuCount;
    private long lastFrameStart;
    private int frameIndex;
    //? if <26.1 {
    private int[][] gpuQueries;
    //?}

    void suspend() {
        lastFrameStart = 0L;
    }

    void beginFrame() {
        if (!ENABLED) return;
        long now = System.nanoTime();
        if (lastFrameStart != 0L && cpuCount < REPORT_INTERVAL) {
            frameTimes[cpuCount] = now - lastFrameStart;
        }
        lastFrameStart = now;
        //? if <26.1 {
        ensureQueries();
        int slot = frameIndex % RING;
        if (slotPending[slot]) {
            collectSlot(slot);
        }
        //?}
        mark(P_START);
    }

    void mark(int point) {
        if (!ENABLED) return;
        cpuMarks[point] = System.nanoTime();
        //? if <26.1 {
        if (gpuQueries != null) {
            GL33.glQueryCounter(gpuQueries[frameIndex % RING][point], GL33.GL_TIMESTAMP);
        }
        //?}
    }

    void endFrame() {
        if (!ENABLED) return;
        mark(P_END);
        long totalCpu = cpuMarks[P_END] - cpuMarks[P_START];
        for (int i = 0; i < SPANS; i++) {
            cpuSum[i] += cpuMarks[i + 1] - cpuMarks[i];
        }
        if (cpuCount < REPORT_INTERVAL) {
            mapCpuTimes[cpuCount] = totalCpu;
        }
        cpuCount++;
        slotPending[frameIndex % RING] = true;
        frameIndex++;
        if (cpuCount >= REPORT_INTERVAL) {
            report();
        }
    }

    //? if <26.1 {
    private void ensureQueries() {
        if (gpuQueries != null) return;
        gpuQueries = new int[RING][SPANS + 1];
        for (int s = 0; s < RING; s++) {
            GL15.glGenQueries(gpuQueries[s]);
        }
    }

    private void collectSlot(int slot) {
        int[] q = gpuQueries[slot];
        if (GL15.glGetQueryObjecti(q[P_END], GL15.GL_QUERY_RESULT_AVAILABLE) == 0) {
            return;
        }
        long[] ts = new long[SPANS + 1];
        for (int i = 0; i <= SPANS; i++) {
            ts[i] = GL33.glGetQueryObjectui64(q[i], GL15.GL_QUERY_RESULT);
        }
        for (int i = 0; i < SPANS; i++) {
            gpuSum[i] += Math.max(0L, ts[i + 1] - ts[i]);
        }
        if (gpuCount < REPORT_INTERVAL) {
            mapGpuTimes[gpuCount] = Math.max(0L, ts[P_END] - ts[P_START]);
        }
        gpuCount++;
        slotPending[slot] = false;
    }
    //?}

    private void report() {
        int n = cpuCount;
        int g = Math.max(1, gpuCount);
        long[] ft = Arrays.copyOf(frameTimes, n);
        long[] mc = Arrays.copyOf(mapCpuTimes, n);
        long[] mg = Arrays.copyOf(mapGpuTimes, gpuCount);
        Arrays.sort(ft);
        Arrays.sort(mc);
        Arrays.sort(mg);
        double avgFrameMs = mean(ft) / 1e6;
        double fps = avgFrameMs > 0 ? 1000.0 / avgFrameMs : 0;
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("MapFrameAudit (%d frames, %.1f FPS | frame p50=%.2fms p95=%.2fms p99=%.2fms | mapCPU p50=%.0fus p95=%.0fus | mapGPU p50=%.0fus p95=%.0fus): ",
                n, fps,
                pct(ft, 0.50) / 1e6, pct(ft, 0.95) / 1e6, pct(ft, 0.99) / 1e6,
                pct(mc, 0.50) / 1e3, pct(mc, 0.95) / 1e3,
                mg.length == 0 ? 0 : pct(mg, 0.50) / 1e3, mg.length == 0 ? 0 : pct(mg, 0.95) / 1e3));
        for (int i = 0; i < SPANS; i++) {
            if (i > 0) sb.append(", ");
            sb.append(String.format("%s=%.0f/%.0fus", NAMES[i], cpuSum[i] / (n * 1e3), gpuCount == 0 ? 0.0 : gpuSum[i] / (g * 1e3)));
        }
        LOGGER.info(sb.toString());
        Arrays.fill(cpuSum, 0L);
        Arrays.fill(gpuSum, 0L);
        cpuCount = 0;
        gpuCount = 0;
    }

    private static double mean(long[] a) {
        long s = 0;
        for (long v : a) s += v;
        return a.length == 0 ? 0 : (double) s / a.length;
    }

    private static long pct(long[] sorted, double p) {
        if (sorted.length == 0) return 0;
        int idx = Math.min(sorted.length - 1, Math.max(0, (int) Math.floor(p * (sorted.length - 1))));
        return sorted[idx];
    }

    @Override
    public void close() {
        //? if <26.1 {
        if (gpuQueries != null) {
            for (int[] q : gpuQueries) {
                GL15.glDeleteQueries(q);
            }
            gpuQueries = null;
        }
        //?}
    }
}
