package com.onlyicing.dnsconsole.engine;

/**
 * Everything a run needs. Values are clamped to sane bounds so the UI cannot create a runaway test.
 *
 * <p>Pacing: a run never sleeps a fixed inter-sample gap any more. Consecutive queries to the
 * same resolver are separated by {@link #MIN_RESOLVER_INTERVAL_MS} so a resolver is not
 * flooded, while unrelated resolvers are measured in parallel.</p>
 */
public final class BenchmarkConfig {

    public static final int DEFAULT_SAMPLES = 8;
    public static final int DEFAULT_TIMEOUT_MS = 2000;
    /** Auto-tuned: one worker per core, bounded so the phone stays responsive. */
    public static final int DEFAULT_WORKERS = autoWorkers();
    /** Kept for source compatibility with the historic fixed gap; no longer used by default. */
    public static final int GAP_MS = 60;
    /** Minimum spacing between two timed queries to the same resolver. */
    public static final int MIN_RESOLVER_INTERVAL_MS = 15;

    public static final int MIN_WORKERS = 1;
    public static final int MAX_WORKERS = 16;
    public static final int MIN_SAMPLES = 3;
    public static final int MAX_SAMPLES = 30;

    public final boolean tcp;
    public final int samples;
    public final int timeoutMs;
    public final int workers;
    public final boolean measureEdge;
    /** Measure a real TCP handshake to each resolver (three connects, median). */
    public final boolean measureTcp;
    /** Extra spacing between samples of one unit; 0 keeps only the per-resolver floor. */
    public final int gapMs;
    /** AUTO, VPN, DIRECT; recorded with the results. */
    public final String path;
    /** Null means the platform default route. */
    public final SocketProvider sockets;

    public BenchmarkConfig(boolean tcp, int samples, int timeoutMs, int workers, boolean measureEdge) {
        this(tcp, samples, timeoutMs, workers, measureEdge, 0, "AUTO", null);
    }

    public BenchmarkConfig(boolean tcp, int samples, int timeoutMs, int workers, boolean measureEdge,
                           int gapMs, String path, SocketProvider sockets) {
        this(tcp, samples, timeoutMs, workers, measureEdge, true, gapMs, path, sockets);
    }

    public BenchmarkConfig(boolean tcp, int samples, int timeoutMs, int workers, boolean measureEdge,
                           boolean measureTcp, int gapMs, String path, SocketProvider sockets) {
        this.tcp = tcp;
        this.samples = clamp(samples, MIN_SAMPLES, MAX_SAMPLES);
        this.timeoutMs = clamp(timeoutMs, 250, 5000);
        this.workers = clamp(workers, MIN_WORKERS, MAX_WORKERS);
        this.measureEdge = measureEdge;
        this.measureTcp = measureTcp;
        this.gapMs = clamp(gapMs, 0, 250);
        this.path = path == null || path.trim().isEmpty() ? "AUTO" : path.trim();
        this.sockets = sockets;
    }

    public String transportLabel() {
        return tcp ? "TCP" : "UDP";
    }

    public String pathLabel() {
        return sockets == null ? path : sockets.label();
    }

    /** Same settings but routed through another path (used by the VPN/Direct comparison). */
    public BenchmarkConfig withPath(String newPath, SocketProvider provider) {
        return new BenchmarkConfig(tcp, samples, timeoutMs, workers, measureEdge, measureTcp,
                gapMs, newPath, provider);
    }

    /** Same settings with another sample count (used by the discovery deep phase). */
    public BenchmarkConfig withSamples(int newSamples) {
        return new BenchmarkConfig(tcp, newSamples, timeoutMs, workers, measureEdge, measureTcp,
                gapMs, path, sockets);
    }

    /** One worker per core, clamped to a range that keeps a phone usable. */
    public static int autoWorkers() {
        int cores = Runtime.getRuntime().availableProcessors();
        return clamp(cores <= 2 ? cores * 2 : cores, 4, 12);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
