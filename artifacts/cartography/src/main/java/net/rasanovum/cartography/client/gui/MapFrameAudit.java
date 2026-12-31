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
    private static final boolean ENABLED = Boolean.getBoolean("cartography.profile")
            || java.nio.file.Files.exists(java.nio.file.Path.of("map_frame_audit.flag"));
    private static final Logger LOGGER = LoggerFactory.getLogger("MapFrameAudit");

    enum Phase {
        START("start"), BINDINGS("bindings"), PLAN("plan"), PARCHMENT("parchment"),
        SELECT("select"), PAGE_TABLE("pageTable"), PREPARE("prepare"), OFFSCREEN_IN("offscreenIn"),
        COVERAGE("coverage"), COMPOSE("compose"), OVERLAY_CLEAR("overlayClear"), OVERLAY_DRAW("overlayDraw"),
        OFFSCREEN_OUT("offscreenOut"), BLIT("blit"), TEARDOWN("teardown");

        final String label;

        Phase(String label) { this.label = label; }
    }

    private static final Phase[] PHASES = Phase.values();
    private static final int END = Phase.TEARDOWN.ordinal();
    private static final int RING = 4;
    private static final int REPORT_INTERVAL = 240;

    private final long[] cpuMarks = ENABLED ? new long[PHASES.length] : null;
    private final long[] cpuSum = ENABLED ? new long[PHASES.length] : null;
    private final long[] gpuSum = ENABLED ? new long[PHASES.length] : null;
    private final long[] frameTimes = ENABLED ? new long[REPORT_INTERVAL] : null;
    private final long[] mapCpuTimes = ENABLED ? new long[REPORT_INTERVAL] : null;
    private final long[] mapGpuTimes = ENABLED ? new long[REPORT_INTERVAL] : null;
    private int marks;
    private int openingFrame = -1;
    private int intervalCount;
    private int cpuCount;
    private int gpuCount;
    private long lastFrameStart;
    private int frameIndex;
    //? if <26.1 {
    private final long[] gpuMarks = ENABLED ? new long[PHASES.length] : null;
    private int[][] gpuQueries;
    private final int[] pendingMarks = ENABLED ? new int[RING] : null;
    private final int[] openingSlots = ENABLED ? new int[RING] : null;
    private int slot;
    //?}

    void suspend() {
        reportOpeningCpu();
        lastFrameStart = 0L;
    }

    void beginFrame() {
        if (!ENABLED) return;
        reportOpeningCpu();
        marks = 0;
        long now = System.nanoTime();
        if (lastFrameStart == 0L) openingFrame = frameIndex;
        else frameTimes[intervalCount++] = now - lastFrameStart;
        lastFrameStart = now;
        //? if <26.1 {
        ensureQueries();
        slot = frameIndex % RING;
        if (pendingMarks[slot] != 0) collectSlot(slot);
        //?}
        mark(Phase.START);
    }

    void mark(Phase phase) {
        if (!ENABLED) return;
        int point = phase.ordinal();
        marks |= 1 << point;
        cpuMarks[point] = System.nanoTime();
        //? if <26.1 {
        if (pendingMarks[slot] == 0) {
            GL33.glQueryCounter(gpuQueries[slot][point], GL33.GL_TIMESTAMP);
        }
        //?}
    }

    void endFrame() {
        if (!ENABLED) return;
        mark(Phase.TEARDOWN);
        mapCpuTimes[cpuCount++] = accumulate(cpuMarks, marks, cpuSum);
        //? if <26.1 {
        if (pendingMarks[slot] == 0) {
            pendingMarks[slot] = marks;
            openingSlots[slot] = openingFrame;
        }
        //?}
        frameIndex++;
        if (cpuCount >= REPORT_INTERVAL) {
            report();
        }
    }

    // A skipped phase ends at the previous mark, so its duration is zero on either timer.
    private static long accumulate(long[] times, int mask, long[] sums) {
        for (int i = 1; i < PHASES.length; i++) {
            if ((mask & (1 << i)) == 0) times[i] = times[i - 1];
            sums[i] += Math.max(0L, times[i] - times[i - 1]);
        }
        return Math.max(0L, times[END] - times[0]);
    }

    // Format after submission so logging is outside the measured first draw.
    private void reportOpeningCpu() {
        if (openingFrame < 0 || openingFrame != frameIndex - 1) return;
        reportOpening("CPU", openingFrame, cpuMarks, marks);
        openingFrame = -1;
    }

    private static void reportOpening(String timer, int frame, long[] times, int mask) {
        StringBuilder spans = new StringBuilder();
        for (int i = 1; i < PHASES.length; i++) {
            if ((mask & (1 << i)) == 0) continue;
            spans.append(' ').append(PHASES[i].label).append('=').append((times[i] - times[i - 1]) / 1000);
        }
        LOGGER.info("Map first draw {} #{} (us) total={}{}", timer, frame, (times[END] - times[0]) / 1000, spans);
    }

    //? if <26.1 {
    private void ensureQueries() {
        if (gpuQueries != null) return;
        gpuQueries = new int[RING][PHASES.length];
        for (int s = 0; s < RING; s++) {
            GL15.glGenQueries(gpuQueries[s]);
        }
    }

    private void collectSlot(int slot) {
        int[] q = gpuQueries[slot];
        if (GL15.glGetQueryObjecti(q[END], GL15.GL_QUERY_RESULT_AVAILABLE) == 0) return;
        int mask = pendingMarks[slot];
        for (int i = 0; i < PHASES.length; i++) {
            if ((mask & (1 << i)) != 0) gpuMarks[i] = GL33.glGetQueryObjectui64(q[i], GL15.GL_QUERY_RESULT);
        }
        mapGpuTimes[gpuCount++] = accumulate(gpuMarks, mask, gpuSum);
        if (openingSlots[slot] >= 0) reportOpening("GPU", openingSlots[slot], gpuMarks, mask);
        pendingMarks[slot] = 0;
    }
    //?}

    private void report() {
        int n = cpuCount;
        int g = Math.max(1, gpuCount);
        long[] ft = Arrays.copyOf(frameTimes, intervalCount);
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
                pct(mg, 0.50) / 1e3, pct(mg, 0.95) / 1e3));
        for (int i = 1; i < PHASES.length; i++) {
            if (i > 1) sb.append(", ");
            sb.append(String.format("%s=%.0f/%.0fus", PHASES[i].label, cpuSum[i] / (n * 1e3), gpuSum[i] / (g * 1e3)));
        }
        LOGGER.info(sb.toString());
        Arrays.fill(cpuSum, 0L);
        Arrays.fill(gpuSum, 0L);
        intervalCount = 0;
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
        reportOpeningCpu();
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
