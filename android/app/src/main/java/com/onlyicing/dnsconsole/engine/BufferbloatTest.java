package com.onlyicing.dnsconsole.engine;

import java.util.List;

/**
 * Runs the loaded-latency test: idle, then real download, real upload and (optionally) both
 * at once, sampling TCP handshake latency throughout.
 *
 * <p>Every phase has a time cap and a byte cap, the load generator closes its connection on
 * stop, and {@link #cancel()} releases both the load and the sampler within about 1.5 s.
 * The result contains only measured samples.</p>
 */
public final class BufferbloatTest {

    public interface Listener {
        void onPhase(String phase);

        void onSample(String phase, double rtt, boolean ok);

        void onLog(String level, String message);

        void onFinished(BufferbloatAnalyzer.Result result);
    }

    private volatile boolean running;
    private volatile boolean cancelled;
    private volatile LoadGenerator download;
    private volatile LoadGenerator upload;
    private volatile LatencySampler sampler;
    private Thread thread;
    private BufferbloatAnalyzer.Result result;
    private long startedAt;

    public boolean running() {
        return running;
    }

    public BufferbloatAnalyzer.Result result() {
        return result;
    }

    public void start(final BufferbloatConfig config, final Listener listener) {
        if (running) return;
        running = true;
        cancelled = false;
        result = null;
        startedAt = System.currentTimeMillis();
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                BufferbloatAnalyzer.Result finished;
                try {
                    finished = execute(config, listener);
                } catch (Exception e) {
                    finished = BufferbloatAnalyzer.unknown("", DnsProber.shortMessage(e));
                } finally {
                    stopLoads();
                    if (sampler != null) sampler.stop();
                    running = false;
                }
                result = finished;
                if (listener != null) listener.onFinished(finished);
            }
        }, "bufferbloat");
        thread.setDaemon(true);
        thread.start();
    }

    private BufferbloatAnalyzer.Result execute(BufferbloatConfig config, Listener listener) {
        log(listener, "INFO", "loaded-latency test started · " + config.trafficEstimate());
        BufferbloatAnalyzer.Phase idle = phase("idle", config, listener, null, null,
                config.idleMs);
        if (cancelled) return build(config, idle, null, null, null);

        BufferbloatAnalyzer.Phase down = phase("download", config, listener,
                new LoadGenerator(config.sockets, config.downloadUrl, LoadGenerator.Kind.DOWNLOAD,
                        config.maxDownloadBytes, config.throttleBytesPerSecond), null,
                config.phaseMs);
        if (cancelled) return build(config, idle, down, null, null);

        BufferbloatAnalyzer.Phase up = phase("upload", config, listener, null,
                new LoadGenerator(config.sockets, config.uploadUrl, LoadGenerator.Kind.UPLOAD,
                        config.maxUploadBytes, config.throttleBytesPerSecond),
                config.phaseMs);
        if (cancelled) return build(config, idle, down, up, null);

        BufferbloatAnalyzer.Phase both = null;
        if (config.combinedPhase) {
            both = phase("combined", config, listener,
                    new LoadGenerator(config.sockets, config.downloadUrl,
                            LoadGenerator.Kind.DOWNLOAD, config.maxDownloadBytes,
                            config.throttleBytesPerSecond),
                    new LoadGenerator(config.sockets, config.uploadUrl,
                            LoadGenerator.Kind.UPLOAD, config.maxUploadBytes,
                            config.throttleBytesPerSecond),
                    config.phaseMs);
        }
        return build(config, idle, down, up, both);
    }

    private BufferbloatAnalyzer.Phase phase(String name, BufferbloatConfig config,
                                            Listener listener, LoadGenerator down,
                                            LoadGenerator up, int durationMs) {
        if (listener != null) listener.onPhase(name);
        download = down;
        upload = up;
        LatencySampler active = new LatencySampler(config.probeHost, config.probePort,
                config.probeIntervalMs, config.probeTimeoutMs, config.sockets);
        sampler = active;
        active.start();
        if (down != null) down.start();
        if (up != null) up.start();
        boolean loaded = down != null || up != null;
        if (loaded && config.warmupMs > 0) sleep(config.warmupMs);
        long phaseStart = System.currentTimeMillis();
        int emitted = 0;
        while (!cancelled && System.currentTimeMillis() - phaseStart < durationMs) {
            sleep(120);
            emitted = emitNew(listener, name, active, emitted);
        }
        active.stop();
        stopLoads();
        emitNew(listener, name, active, emitted);
        List<LatencySampler.Sample> samples = active.samples();
        long bytes = 0;
        if (down != null) bytes += down.bytes();
        if (up != null) bytes += up.bytes();
        BufferbloatAnalyzer.Phase phase = BufferbloatAnalyzer.phase(name,
                LatencySampler.rtts(samples), LatencySampler.failures(samples), bytes);
        log(listener, "INFO", name + ": median " + phase.medianText() + " · "
                + samples.size() + " probes · " + (bytes / 1024) + " KB loaded");
        // Let the link drain so the next phase starts from a quiet queue.
        if (loaded) sleep(400);
        return phase;
    }

    /** Streams samples collected since the last call so the UI timeline is live. */
    private static int emitNew(Listener listener, String phase, LatencySampler sampler,
                               int emitted) {
        List<LatencySampler.Sample> now = sampler.samples();
        int index = emitted;
        while (index < now.size()) {
            LatencySampler.Sample sample = now.get(index++);
            if (listener != null) listener.onSample(phase, sample.rtt, sample.ok);
        }
        return index;
    }

    /** Cancels the run; the load sockets and the sampler are released immediately. */
    public void cancel() {
        if (!running) return;
        cancelled = true;
        stopLoads();
        LatencySampler active = sampler;
        if (active != null) active.stop();
        Thread worker = thread;
        if (worker != null && worker != Thread.currentThread()) {
            try {
                worker.join(2500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void stopLoads() {
        LoadGenerator down = download;
        LoadGenerator up = upload;
        download = null;
        upload = null;
        if (down != null) down.stop();
        if (up != null) up.stop();
    }

    private BufferbloatAnalyzer.Result build(BufferbloatConfig config,
                                             BufferbloatAnalyzer.Phase idle,
                                             BufferbloatAnalyzer.Phase down,
                                             BufferbloatAnalyzer.Phase up,
                                             BufferbloatAnalyzer.Phase both) {
        long downloadBytes = down == null ? 0 : down.bytes;
        long uploadBytes = up == null ? 0 : up.bytes;
        String path = config.sockets == null ? "" : config.sockets.label();
        BufferbloatAnalyzer.Result built = new BufferbloatAnalyzer.Result(idle, down, up, both,
                System.currentTimeMillis() - startedAt, downloadBytes, uploadBytes, cancelled,
                path, "", startedAt);
        if (cancelled) {
            // Partial numbers are kept, but they are labelled: a cancelled run is not a grade.
            return built;
        }
        return built;
    }

    private void sleep(long ms) {
        if (ms <= 0) return;
        long end = System.currentTimeMillis() + ms;
        while (!cancelled && System.currentTimeMillis() < end) {
            try {
                Thread.sleep(Math.min(50, Math.max(1, end - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static void log(Listener listener, String level, String message) {
        if (listener != null) listener.onLog(level, message);
    }
}
