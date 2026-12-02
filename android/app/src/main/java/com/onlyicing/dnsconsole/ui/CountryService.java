package com.onlyicing.dnsconsole.ui;

import com.onlyicing.dnsconsole.engine.CountryDetector;
import com.onlyicing.dnsconsole.engine.CountryDirectory;
import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.LogBus;
import com.onlyicing.dnsconsole.engine.Resolver;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Drives country detection for the resolvers the app is about to benchmark, or for the
 * rows already on screen (the standalone action).
 *
 * <p>This is what was missing in 2.3.0: detection existed only inside the discovery
 * dialog, so a normal benchmark never looked a country up and the country filter stayed
 * empty. The service owns one {@link CountryDetector}, runs it on a daemon thread (never
 * on the probe pool, so DNS measurements are not distorted), reuses cached verdicts,
 * persists every verdict in the shared {@link CountryDirectory} and reports each result
 * so the table and the filter update live.</p>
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
    }

    /** A standalone request can cover every visible resolver; the cap keeps it bounded. */
    public static final int DEFAULT_LIMIT = 64;

    private final CountryDirectory directory;
    private final CountryDetector detector;

    private Thread thread;
    private Listener listener;
    private volatile boolean running;
    private volatile boolean cancelled;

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

    public void start(List<Resolver> resolvers, Listener callback) {
        start(resolvers, DEFAULT_LIMIT, callback);
    }

    /** Starts one bounded batch; a second start while running is ignored. */
    public synchronized void start(List<Resolver> resolvers, int limit, Listener callback) {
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
        this.listener = callback;
        this.running = true;
        this.cancelled = false;
        this.detector.reset();
        final int cached = cachedCount(unique);
        LogBus.log("INFO", "country detection started · " + unique.size() + " resolvers ("
                + cached + " cached) · " + CountryDetector.DEFAULT_REPEATS + " repeats per resolver");
        if (callback != null) callback.onStart(unique.size(), cached);
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                int known = 0;
                int unknown = 0;
                int failed = 0;
                for (Resolver resolver : unique) {
                    if (cancelled || detector.isCancelled()) break;
                    CountryVerdict cachedVerdict = directory == null ? null : directory.get(resolver.address);
                    if (cachedVerdict != null && cachedVerdict.known()) {
                        resolver.applyCountry(cachedVerdict.countryCode, cachedVerdict.countryName,
                                cachedVerdict.confidence.label());
                        known++;
                        notifyVerdict(resolver, cachedVerdict, true);
                        continue;
                    }
                    CountryVerdict verdict;
                    try {
                        verdict = detector.detect(resolver);
                    } catch (RuntimeException e) {
                        failed++;
                        LogBus.log("ERROR", "country detection failed for " + resolver.address
                                + ": " + e);
                        continue;
                    }
                    if (directory != null) directory.put(verdict);
                    resolver.applyCountry(verdict.countryCode, verdict.countryName,
                            verdict.confidence.label());
                    if (verdict.known()) known++;
                    else unknown++;
                    notifyVerdict(resolver, verdict, false);
                }
                boolean stopped = cancelled || detector.isCancelled();
                running = false;
                LogBus.log(stopped ? "WARN" : "INFO", "country detection " + (stopped
                        ? "stopped" : "finished") + " · " + known + "/" + unique.size()
                        + " known · " + unknown + " unknown · " + failed + " failed");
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

    private void notifyVerdict(Resolver resolver, CountryVerdict verdict, boolean cached) {
        Listener current = listener;
        if (current == null) return;
        try {
            current.onVerdict(resolver, verdict, cached);
        } catch (RuntimeException e) {
            LogBus.log("ERROR", "country verdict listener failed: " + e);
        }
    }

    private int cachedCount(List<Resolver> resolvers) {
        if (directory == null) return 0;
        int count = 0;
        for (Resolver resolver : resolvers) {
            CountryVerdict verdict = directory.get(resolver.address);
            if (verdict != null && verdict.known()) count++;
        }
        return count;
    }
}
