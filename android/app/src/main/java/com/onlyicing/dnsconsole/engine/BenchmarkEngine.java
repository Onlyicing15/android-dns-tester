package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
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
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs a benchmark: one task per (resolver, target hostname) plus one endpoint task per
 * target. Work is bounded by the configured worker count; every callback may arrive on a
 * worker thread, so the UI layer must marshal to the main thread.
 *
 * <p>Scheduling: units run in parallel up to {@link BenchmarkConfig#workers}; the samples
 * inside a unit stay sequential so per-resolver samples remain comparable and jitter keeps
 * its meaning. Consecutive queries to one resolver are paced by
 * {@link BenchmarkConfig#MIN_RESOLVER_INTERVAL_MS} instead of a fixed 60 ms sleep per
 * sample, which was the dominant cost of the previous implementation.</p>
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

    private volatile boolean cancelled;
    private volatile boolean running;
    private volatile ExecutorService pool;

    public BenchmarkEngine(Prober prober, EdgeProber edgeProber) {
        if (prober == null || edgeProber == null) throw new IllegalArgumentException("probers required");
        this.prober = prober;
        this.edgeProber = edgeProber;
    }

    public boolean isRunning() {
        return running;
    }

    public void start(final BenchmarkConfig config, final List<Resolver> resolvers,
                      final List<TargetService> targets, final Listener listener) {
        if (running) throw new IllegalStateException("a benchmark is already running");
        if (resolvers.isEmpty()) throw new IllegalArgumentException("select at least one resolver");
        if (targets.isEmpty()) throw new IllegalArgumentException("select at least one target");
        running = true;
        cancelled = false;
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
        Thread coordinator = new Thread(new Runnable() {
            @Override
            public void run() {
                execute(config, resolvers, targets, listener);
            }
        }, "dns-benchmark");
        coordinator.setDaemon(true);
        coordinator.start();
    }

    /** Requests a stop; in-flight probes end when their socket timeout expires. */
    public void cancel() {
        cancelled = true;
        ExecutorService p = pool;
        if (p != null) p.shutdownNow();
    }

    private void execute(BenchmarkConfig config, List<Resolver> resolvers,
                         List<TargetService> targets, Listener listener) {
        long startedAt = System.currentTimeMillis();
        List<UnitResult> units = Collections.synchronizedList(new ArrayList<UnitResult>());
        List<EdgeResult> edges = Collections.synchronizedList(new ArrayList<EdgeResult>());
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
                    futures.add(pool.submit(new Runnable() {
                        @Override
                        public void run() {
                            if (cancelled) return;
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
                for (final TargetService target : targets) {
                    for (final String host : target.hosts) {
                        futures.add(pool.submit(new Runnable() {
                            @Override
                            public void run() {
                                if (cancelled) return;
                                inFlight.incrementAndGet();
                                try {
                                    UnitResult unit = measure(resolver, target, host, config,
                                            pacer(pacers, resolver));
                                    units.add(unit);
                                    listener.onUnit(unit);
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
                try {
                    future.get();
                } catch (CancellationException e) {
                    // cancelled before this unit started
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    listener.onLog("ERROR", "probe task failed: " + cause);
                }
            }
        } finally {
            ExecutorService p = pool;
            if (p != null) p.shutdown();
            running = false;
            RunSummary summary = new RunSummary(units, edges, cancelled, startedAt,
                    System.currentTimeMillis() - startedAt, config, resolvers, targets,
                    config.pathLabel(), "");
            listener.onLog(cancelled ? "WARN" : "INFO", (cancelled ? "run cancelled" : "run finished")
                    + " · " + units.size() + " units · " + (summary.durationMs / 1000.0) + " s");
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
            if (cancelled) break;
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
