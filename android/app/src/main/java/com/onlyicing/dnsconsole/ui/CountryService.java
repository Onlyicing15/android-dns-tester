package com.onlyicing.dnsconsole.ui;

import com.onlyicing.dnsconsole.engine.CountryDetector;
import com.onlyicing.dnsconsole.engine.CountryDirectory;
import com.onlyicing.dnsconsole.engine.CountryMonitor;
import com.onlyicing.dnsconsole.engine.CountryStore;
import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.LogBus;
import com.onlyicing.dnsconsole.engine.Resolver;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Drives country detection for the resolvers the app is about to benchmark, or for the
 * rows already on screen (the independent monitor).
 *
 * <p>Detection runs on a daemon thread — never on the probe pool, so DNS measurements are
 * not distorted — and is planned through {@link CountryMonitor}: fresh records are reused,
 * stale/expired/missing ones are queued, private addresses are skipped without a request,
 * and a failed refresh keeps the last known valid country as STALE. Every verdict is
 * recorded in the shared {@link CountryDirectory} and reported so the table, the flags and
 * the filter update live.</p>
 *
 * <p>Cancelling stops the batch and closes in-flight lookups; verdicts that already
 * completed stay recorded.</p>
 */
public final class CountryService {

    public interface Listener {
        /** Called before the first lookup: how many resolvers will be examined and reused. */
        void onStart(int total, int cached);

        /** One resolver finished (or was answered from the cache) — may be on a worker thread. */
        void onVerdict(Resolver resolver, CountryVerdict verdict, boolean cached);

        /** The batch ended: counts are final, cancelled says whether it was stopped early. */
        void onFinished(int known, int unknown, boolean cancelled);

        /**
         * Live counters for the monitor UI. Default so the existing benchmark-path
         * listener keeps working unchanged.
         */
        default void onProgress(int processed, int total, int known, int unknown, int failed,
                                int skipped, int remaining) {
        }
    }

    /** A standalone request can cover every visible resolver; the cap keeps it bounded. */
    public static final int DEFAULT_LIMIT = 64;

    private final CountryDirectory directory;
    private final CountryDetector detector;

    private Thread thread;
    private Listener listener;
    private volatile boolean running;
    private volatile boolean cancelled;
    private volatile boolean forceRefresh;

    public CountryService(CountryDirectory directory) {
        this(directory, new CountryDetector());
    }

    public CountryService(CountryDirectory directory, CountryDetector detector) {
        this.directory = directory;
        this.detector = detector == null ? new CountryDetector() : detector;
    }

    public boolean isRunning() {
        return running;
    }

    /** Test seam: plans are inspected without starting a thread. */
    public CountryMonitor.Plan plan(List<Resolver> resolvers, boolean force) {
        return new CountryMonitor(directory, null)
                .plan(addresses(resolvers, DEFAULT_LIMIT), System.currentTimeMillis(), force);
    }

    public void start(List<Resolver> resolvers, Listener callback) {
        start(resolvers, DEFAULT_LIMIT, false, callback);
    }

    /** Starts one bounded batch; a second start while running is ignored. */
    public synchronized void start(List<Resolver> resolvers, int limit, Listener callback) {
        start(resolvers, limit, false, callback);
    }

    /**
     * Starts one bounded batch. {@code forceRefresh} re-queries even fresh records, which
     * is what the monitor's Refresh action does.
     */
    public synchronized void start(List<Resolver> resolvers, int limit, boolean forceRefresh,
                                   Listener callback) {
        if (running) {
            LogBus.log("INFO", "country detection already running");
            return;
        }
        if (resolvers == null || resolvers.isEmpty()) {
            LogBus.log("INFO", "country detection not started · no resolvers");
            if (callback != null) callback.onFinished(0, 0, false);
            return;
        }
        final List<Resolver> unique = new ArrayList<>();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (Resolver resolver : resolvers) {
            if (resolver == null || resolver.address == null) continue;
            if (seen.put(resolver.key(), Boolean.TRUE) != null) continue;
            unique.add(resolver);
            if (unique.size() >= Math.max(1, limit)) break;
        }
        if (unique.isEmpty()) {
            LogBus.log("INFO", "country detection not started · no usable addresses");
            if (callback != null) callback.onFinished(0, 0, false);
            return;
        }
        final long now = System.currentTimeMillis();
        final CountryMonitor monitor = new CountryMonitor(directory, null);
        final CountryMonitor.Plan plan = monitor.plan(addresses(unique, unique.size()), now,
                forceRefresh);
        this.listener = callback;
        this.running = true;
        this.cancelled = false;
        this.forceRefresh = forceRefresh;
        this.detector.reset();
        LogBus.log("INFO", "country detection started · " + plan.summary()
                + " · " + CountryDetector.DEFAULT_REPEATS + " repeats per queued resolver");
        if (callback != null) {
            callback.onStart(plan.total(), plan.reusedCount());
            callback.onProgress(0, plan.total(), 0, 0, 0, plan.skippedCount(), plan.queued());
        }
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                int known = 0;
                int unknown = 0;
                int failed = 0;
                int processed = 0;
                Map<String, Resolver> byAddress = new LinkedHashMap<>();
                for (Resolver resolver : unique) {
                    String key = resolver.key();
                    if (key != null) byAddress.put(key, resolver);
                }
                for (String address : plan.reused) {
                    if (cancelled || detector.isCancelled()) break;
                    CountryVerdict cachedVerdict = directory == null ? null : directory.get(address);
                    Resolver resolver = byAddress.get(address);
                    if (cachedVerdict == null || resolver == null) continue;
                    apply(resolver, cachedVerdict, now);
                    known++;
                    processed++;
                    notifyVerdict(resolver, cachedVerdict, true);
                    notifyProgress(processed, plan, known, unknown, failed);
                }
                for (String address : plan.privateAddresses) {
                    Resolver resolver = byAddress.get(address);
                    if (resolver == null) continue;
                    // Stored as PRIVATE with no expiry: it is never queried again.
                    CountryVerdict privateVerdict = CountryVerdict.privateAddress(address);
                    if (directory != null) directory.put(privateVerdict);
                    CountryDirectory.applyTo(resolver, privateVerdict, now);
                    notifyVerdict(resolver, privateVerdict, true);
                }
                for (String address : plan.queue) {
                    if (cancelled || detector.isCancelled()) break;
                    Resolver resolver = byAddress.get(address);
                    if (resolver == null) continue;
                    CountryVerdict verdict;
                    try {
                        verdict = detector.detect(resolver);
                    } catch (RuntimeException e) {
                        failed++;
                        processed++;
                        LogBus.log("ERROR", "country detection failed for " + address + ": " + e);
                        notifyProgress(processed, plan, known, unknown, failed);
                        continue;
                    }
                    CountryVerdict previous = directory == null ? null : directory.get(address);
                    CountryVerdict stored = CountryStore.merge(previous, verdict, now);
                    if (directory != null && stored != null) directory.put(stored);
                    CountryVerdict.Status status = stored == null
                            ? CountryVerdict.Status.UNKNOWN : stored.statusAt(now);
                    apply(resolver, stored, now);
                    switch (status) {
                        case FRESH:
                        case STALE:
                            known++;
                            break;
                        case FAILED:
                            failed++;
                            break;
                        default:
                            unknown++;
                            break;
                    }
                    processed++;
                    notifyVerdict(resolver, stored, false);
                    notifyProgress(processed, plan, known, unknown, failed);
                }
                boolean stopped = cancelled || detector.isCancelled();
                running = false;
                LogBus.log(stopped ? "WARN" : "INFO", "country detection " + (stopped
                        ? "stopped" : "finished") + " · " + known + "/" + plan.total()
                        + " known · " + unknown + " unknown · " + failed + " failed · "
                        + plan.skippedCount() + " skipped");
                Listener current = listener;
                listener = null;
                if (current != null) current.onFinished(known, unknown, stopped);
            }
        }, "dns-country-service");
        thread.setDaemon(true);
        thread.start();
    }

    public void cancel() {
        if (!running) return;
        cancelled = true;
        detector.cancel();
        Thread current = thread;
        if (current != null) current.interrupt();
        LogBus.log("WARN", "country detection cancel requested");
    }

    /** True for the batch currently running when it was started by Refresh. */
    public boolean isForced() {
        return running && forceRefresh;
    }

    private void apply(Resolver resolver, CountryVerdict verdict, long now) {
        if (resolver == null || verdict == null) return;
        resolver.applyCountryState(verdict.displayCode(now), verdict.countryName,
                verdict.confidence.label(), verdict.statusAt(now).name(), verdict.region);
        resolver.countryCheckedAt = verdict.detectedAt;
    }

    private void notifyProgress(int processed, CountryMonitor.Plan plan, int known, int unknown,
                                int failed) {
        Listener current = listener;
        if (current == null) return;
        try {
            current.onProgress(processed, plan.total(), known, unknown, failed,
                    plan.skippedCount(), Math.max(0, plan.queued() - processed));
        } catch (RuntimeException e) {
            LogBus.log("ERROR", "country progress listener failed: " + e);
        }
    }

    private void notifyVerdict(Resolver resolver, CountryVerdict verdict, boolean cached) {
        Listener current = listener;
        if (current == null) return;
        try {
            current.onVerdict(resolver, verdict, cached);
        } catch (RuntimeException e) {
            LogBus.log("ERROR", "country verdict listener failed: " + e);
        }
    }

    private static List<String> addresses(List<Resolver> resolvers, int limit) {
        List<String> out = new ArrayList<>();
        if (resolvers == null) return out;
        for (Resolver resolver : resolvers) {
            if (resolver == null || resolver.address == null) continue;
            out.add(resolver.address);
            if (out.size() >= Math.max(1, limit)) break;
        }
        return out;
    }
}
