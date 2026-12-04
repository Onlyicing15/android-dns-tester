package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs a benchmark: one task per (resolver, target hostname) plus one endpoint task per
 * target. Work is bounded by the configured worker count; every callback may arrive on a
 * worker thread, so the UI layer must marshal to the main thread.
 *
 * <p>Scheduling: units run in parallel up to {@link BenchmarkConfig#workers}; the samples
 * inside a unit stay sequential so per-resolver samples remain comparable and jitter keeps
 * its meaning.</p>
 *
 * <p>Control: {@link #pause()} stops new samples at the next sample boundary,
 * {@link #resume()} continues, and {@link #cancel()} refuses new work, closes every open
 * socket immediately and keeps the units that already completed. A cancelled run is a
 * partial result, not an empty one.</p>
 */
public final class BenchmarkEngine {

    public interface Listener {
        void onLog(String level, String message);

        void onProgress(int completed, int total);

        void onUnit(UnitResult unit);

        void onFinished(RunSummary summary);

        /** Estimated remaining time in milliseconds; called at most every 250 ms. */
        default void onEta(long etaMs, int inFlight) {
        }
    }

    public interface Prober {
        ProbeOutcome probe(Resolver resolver, String host, boolean cacheBust, BenchmarkConfig config);
    }

    public interface EdgeProber {
        EdgeResult probe(TargetService target, BenchmarkConfig config);
    }

    private static final long ETA_INTERVAL_NANOS = 250_000_000L;

    private final Prober prober;
    private final EdgeProber edgeProber;
    private final TcpHandshake handshake;

    private volatile boolean cancelled;
    private volatile boolean running;
    private volatile ExecutorService pool;
    private volatile Thread coordinator;
    private volatile ScanControl control = new ScanControl();

    public BenchmarkEngine(Prober prober, EdgeProber edgeProber) {
        this(prober, edgeProber, TcpHandshake.real());
    }

    public BenchmarkEngine(Prober prober, EdgeProber edgeProber, TcpHandshake handshake) {
        if (prober == null || edgeProber == null) throw new IllegalArgumentException("probers required");
        this.prober = prober;
        this.edgeProber = edgeProber;
        this.handshake = handshake;
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isPaused() {
        return control.isPaused();
    }

    public void pause() {
        control.pause();
    }

    public void resume() {
        control.resume();
    }

    public void start(final BenchmarkConfig config, final List<Resolver> resolvers,
                      final List<TargetService> targets, final Listener listener) {
        if (running) throw new IllegalStateException("a benchmark is already running");
        if (resolvers.isEmpty()) throw new IllegalArgumentException("select at least one resolver");
        if (targets.isEmpty()) throw new IllegalArgumentException("select at least one target");
        running = true;
        cancelled = false;
        control = new ScanControl();
        if (prober instanceof Abortable) ((Abortable) prober).reset();
        final AtomicInteger threadIds = new AtomicInteger();
        ThreadFactory factory = new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "dns-probe-" + threadIds.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        };
        pool = Executors.newFixedThreadPool(config.workers, factory);
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                execute(config, resolvers, targets, listener);
            }
        }, "dns-benchmark");
        thread.setDaemon(true);
        coordinator = thread;
        thread.start();
    }

    /**
     * Requests a stop. Every open socket is closed before this returns, so in-flight
     * probes fail fast instead of waiting for their timeout, and no further sample is
     * scheduled. Completed units are preserved in the final summary.
     */
    public void cancel() {
        cancelled = true;
        control.cancel();
        if (prober instanceof Abortable) ((Abortable) prober).abort();
        ExecutorService p = pool;
        if (p != null) p.shutdownNow();
        Thread thread = coordinator;
        if (thread != null) thread.interrupt();
    }

    private void execute(BenchmarkConfig config, List<Resolver> resolvers,
                         List<TargetService> targets, Listener listener) {
        long startedAt = System.currentTimeMillis();
        List<UnitResult> units = Collections.synchronizedList(new ArrayList<UnitResult>());
        List<EdgeResult> edges = Collections.synchronizedList(new ArrayList<EdgeResult>());
        // Units are added and delivered to the listener under this gate. The run finalizer
        // takes the same gate before snapshotting, so a unit that was delivered is always
        // present in the final summary and no unit is delivered after onFinished.
        final Object unitGate = new Object();
        final AtomicBoolean unitsClosed = new AtomicBoolean();
        final Map<String, Double> tcp = new ConcurrentHashMap<>();
        final AtomicInteger done = new AtomicInteger();
        int totalUnits = 0;
        for (TargetService target : targets) totalUnits += target.hosts.size() * resolvers.size();
        final int total = Math.max(1, totalUnits);
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicInteger lastEtaAt = new AtomicInteger();

        listener.onLog("INFO", "run started · " + config.transportLabel() + " · "
                + config.samples + " samples/resolver · " + resolvers.size() + " resolvers × "
                + targets.size() + " targets · " + config.workers + " workers · path "
                + config.pathLabel());
        listener.onLog("DEBUG", "timed queries use a random leading label (cache-busted); "
                + "each hostname is verified once with a real lookup · pacing "
                + Math.max(config.gapMs, BenchmarkConfig.MIN_RESOLVER_INTERVAL_MS)
                + " ms per resolver (no fixed sleep)");
        listener.onProgress(0, total);

        final Map<String, Pacer> pacers = new ConcurrentHashMap<>();
        final long beginNanos = System.nanoTime();
        List<Future<?>> futures = new ArrayList<>();
        try {
            if (config.measureEdge) {
                for (final TargetService target : targets) {
                    if (cancelled) break;
                    futures.add(pool.submit(new Runnable() {
                        @Override
                        public void run() {
                            if (!control.await()) return;
                            inFlight.incrementAndGet();
                            try {
                                EdgeResult edge = edgeProber.probe(target, config);
                                edges.add(edge);
                                if (edge.hasMeasurement()) {
                                    listener.onLog("INFO", "endpoint " + target.name + " → "
                                            + edge.address + " · " + fmt(edge.median) + " ms median (TCP "
                                            + target.port + ")");
                                } else {
                                    listener.onLog("WARN", "endpoint " + target.name + " unreachable"
                                            + (edge.error == null ? "" : ": " + edge.error));
                                }
                            } finally {
                                inFlight.decrementAndGet();
                            }
                        }
                    }));
                }
            }
            for (final Resolver resolver : resolvers) {
                if (cancelled) break;
                // The handshake for a resolver is queued directly in front of that resolver's
                // own measurements, never as one stage ahead of every measurement. Submitting
                // all handshakes first turned the bounded pool into a handshake-only stage, so
                // with thousands of resolvers not a single unit completed: the results table
                // stayed empty at 0/N while the handshake log kept growing.
                if (config.measureTcp && handshake != null) {
                    futures.add(pool.submit(new Runnable() {
                        @Override
                        public void run() {
                            if (!control.await()) return;
                            inFlight.incrementAndGet();
                            try {
                                double median = handshake.medianMillis(resolver.address,
                                        DnsProber.DNS_PORT, Math.min(config.timeoutMs, 900));
                                if (median > 0) tcp.put(resolver.key(), median);
                                listener.onLog(median > 0 ? "DEBUG" : "DEBUG",
                                        "TCP handshake " + resolver.name + ": "
                                                + (median > 0 ? fmt(median) + " ms" : "no handshake"));
                            } finally {
                                inFlight.decrementAndGet();
                            }
                        }
                    }));
                }
                for (final TargetService target : targets) {
                    for (final String host : target.hosts) {
                        if (cancelled) break;
                        futures.add(pool.submit(new Runnable() {
                            @Override
                            public void run() {
                                if (!control.await()) return;
                                inFlight.incrementAndGet();
                                try {
                                    UnitResult unit = measure(resolver, target, host, config,
                                            pacer(pacers, resolver));
                                    synchronized (unitGate) {
                                        if (unitsClosed.get()) return;
                                        units.add(unit);
                                        listener.onUnit(unit);
                                    }
                                    int completed = done.incrementAndGet();
                                    listener.onProgress(completed, total);
                                    long elapsed = System.nanoTime() - beginNanos;
                                    if (completed > 0 && elapsed > 0
                                            && elapsed - lastEtaAt.get() > ETA_INTERVAL_NANOS) {
                                        lastEtaAt.set((int) Math.min(Integer.MAX_VALUE, elapsed));
                                        long eta = (long) ((double) elapsed / completed
                                                * (total - completed) / 1_000_000.0);
                                        listener.onEta(eta, inFlight.get());
                                    }
                                    int lossPct = (int) Math.round(100.0 - unit.successRate * 100.0);
                                    String level = lossPct >= 50 ? "WARN" : "DEBUG";
                                    listener.onLog(level, resolver.name + " · " + host + " · "
                                            + fmt(unit.median) + " ms median · loss " + lossPct + "%"
                                            + failureSuffix(unit)
                                            + (unit.verified ? "" : " · VERIFY FAILED ("
                                            + (unit.verifyError == null ? "no answer" : unit.verifyError) + ")"));
                                } catch (RuntimeException e) {
                                    listener.onLog("ERROR", "probe task failed: " + e);
                                } finally {
                                    inFlight.decrementAndGet();
                                }
                            }
                        }));
                    }
                }
            }

            for (Future<?> future : futures) {
                // Poll instead of blocking indefinitely: a stop must finish the run even if
                // a worker is wedged inside a platform socket call.
                while (true) {
                    if (cancelled) break;
                    try {
                        future.get(150, java.util.concurrent.TimeUnit.MILLISECONDS);
                        break;
                    } catch (java.util.concurrent.TimeoutException e) {
                        // still running; re-check the cancel flag
                    } catch (CancellationException e) {
                        break;
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    } catch (ExecutionException e) {
                        Throwable cause = e.getCause() == null ? e : e.getCause();
                        listener.onLog("ERROR", "probe task failed: " + cause);
                        break;
                    }
                }
                if (cancelled) break;
            }
        } finally {
            ExecutorService p = pool;
            if (p != null) p.shutdown();
            if (prober instanceof Abortable) ((Abortable) prober).closeAll();
            running = false;
            List<UnitResult> deliveredUnits;
            synchronized (unitGate) {
                unitsClosed.set(true);
                deliveredUnits = new ArrayList<>(units);
            }
            List<EdgeResult> deliveredEdges;
            synchronized (edges) {
                deliveredEdges = new ArrayList<>(edges);
            }
            RunSummary summary = new RunSummary(deliveredUnits, deliveredEdges, cancelled,
                    startedAt, System.currentTimeMillis() - startedAt, config, resolvers,
                    targets, config.pathLabel(), "", tcp, control.pausedMillis());
            listener.onLog(cancelled ? "WARN" : "INFO", (cancelled ? "run cancelled" : "run finished")
                    + " · " + deliveredUnits.size() + " units · " + (summary.durationMs / 1000.0) + " s");
            listener.onFinished(summary);
        }
    }

    private static String failureSuffix(UnitResult unit) {
        StringBuilder sb = new StringBuilder();
        if (unit.timeouts > 0) sb.append(" · ").append(unit.timeouts).append(" timeouts");
        if (unit.connectionFailures > 0) sb.append(" · ").append(unit.connectionFailures).append(" conn-fail");
        if (unit.invalidReplies > 0) sb.append(" · ").append(unit.invalidReplies).append(" invalid");
        return sb.toString();
    }

    private static Pacer pacer(Map<String, Pacer> pacers, Resolver resolver) {
        Pacer pacer = pacers.get(resolver.key());
        if (pacer == null) {
            Pacer created = new Pacer();
            Pacer existing = pacers.putIfAbsent(resolver.key(), created);
            pacer = existing == null ? created : existing;
        }
        return pacer;
    }

    private UnitResult measure(Resolver resolver, TargetService target, String host,
                               BenchmarkConfig config, Pacer pacer) {
        boolean verified = false;
        String verifiedAddress = null;
        String verifyError = null;

        if (!control.await()) {
            return new UnitResult(resolver, target, host, new ArrayList<Double>(), 0,
                    new ArrayList<String>(), false, null, "cancelled before the first probe");
        }
        ProbeOutcome check = prober.probe(resolver, host, false, config);
        if (check.ok && check.address != null) {
            verified = true;
            verifiedAddress = check.address;
        } else if (check.ok) {
            verifyError = DnsMessage.rcodeName(check.rcode) + " (no address)";
        } else {
            verifyError = check.error == null ? "no answer" : check.error;
        }

        List<Double> samples = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int failures = 0;
        int timeouts = 0;
        int connectionFailures = 0;
        int invalidReplies = 0;
        for (int i = 0; i < config.samples; i++) {
            if (!control.await()) break;
            if (i > 0) pacer.await(config.gapMs);
            ProbeOutcome outcome = prober.probe(resolver, host, true, config);
            if (outcome.ok) {
                samples.add(outcome.ms);
            } else {
                failures++;
                switch (outcome.kind) {
                    case TIMEOUT:
                        timeouts++;
                        break;
                    case CONNECTION:
                        connectionFailures++;
                        break;
                    default:
                        invalidReplies++;
                        break;
                }
                if (errors.size() < 3) errors.add(outcome.error == null ? "failed" : outcome.error);
            }
        }
        return new UnitResult(resolver, target, host, samples, failures, errors,
                verified, verifiedAddress, verifyError, timeouts, connectionFailures, invalidReplies);
    }

    /**
     * Spaces consecutive queries to the same resolver. Unlike the old fixed sleep this never
     * idles when the previous query already took longer than the floor.
     */
    private static final class Pacer {
        private long lastNanos;

        synchronized void await(int gapMs) {
            long now = System.nanoTime();
            long spacing = Math.max(gapMs, BenchmarkConfig.MIN_RESOLVER_INTERVAL_MS) * 1_000_000L;
            long target = lastNanos == 0 ? now : lastNanos + spacing;
            if (target > now) {
                long sleepMs = (target - now) / 1_000_000L;
                if (sleepMs > 0) {
                    try {
                        Thread.sleep(sleepMs);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
            lastNanos = System.nanoTime();
        }
    }

    private static String fmt(double value) {
        return String.format(Locale.US, "%.1f", value);
    }
}
