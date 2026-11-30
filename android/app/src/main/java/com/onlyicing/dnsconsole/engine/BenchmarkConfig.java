package com.onlyicing.dnsconsole.engine;

/** Everything a run needs. Values are clamped to sane bounds so the UI cannot create a runaway test. */
public final class BenchmarkConfig {

    public static final int DEFAULT_SAMPLES = 8;
    public static final int DEFAULT_TIMEOUT_MS = 2000;
    public static final int DEFAULT_WORKERS = 4;
    public static final int GAP_MS = 60;

    public final boolean tcp;
    public final int samples;
    public final int timeoutMs;
    public final int workers;
    public final boolean measureEdge;

    public BenchmarkConfig(boolean tcp, int samples, int timeoutMs, int workers, boolean measureEdge) {
        this.tcp = tcp;
        this.samples = clamp(samples, 3, 30);
        this.timeoutMs = clamp(timeoutMs, 250, 5000);
        this.workers = clamp(workers, 1, 8);
        this.measureEdge = measureEdge;
    }

    public String transportLabel() {
        return tcp ? "TCP" : "UDP";
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
