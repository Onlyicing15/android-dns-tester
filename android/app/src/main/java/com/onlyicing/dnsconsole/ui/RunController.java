package com.onlyicing.dnsconsole.ui;

import android.content.Context;

import com.onlyicing.dnsconsole.engine.BenchmarkConfig;
import com.onlyicing.dnsconsole.engine.BenchmarkEngine;
import com.onlyicing.dnsconsole.engine.ComparisonReport;
import com.onlyicing.dnsconsole.engine.ConnectProber;
import com.onlyicing.dnsconsole.engine.DnsProber;
import com.onlyicing.dnsconsole.engine.LogBus;
import com.onlyicing.dnsconsole.engine.NetworkFacts;
import com.onlyicing.dnsconsole.engine.NetworkPath;
import com.onlyicing.dnsconsole.engine.NetworkScanner;
import com.onlyicing.dnsconsole.engine.PathRoute;
import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.RunSummary;
import com.onlyicing.dnsconsole.engine.TargetService;
import com.onlyicing.dnsconsole.engine.TcpHandshake;
import com.onlyicing.dnsconsole.engine.UnitResult;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Owns the running benchmark and its results independently of the Activity, so rotating
 * the phone does not cancel a test or throw its measurements away.
 *
 * <p>Path handling is real: the controller scans the device's networks, binds the process
 * (and its TCP sockets) to the requested network, verifies the binding with a handshake,
 * and only then starts measuring. A path that is blocked or missing produces an explicit
 * attempt record with the platform's reason; no results are ever attributed to a path that
 * was not used. COMPARE runs VPN and Direct back to back with identical settings.</p>
 */
public final class RunController {

    public interface Ui {
        void onProgress(int completed, int total);

        void onUnit(UnitResult unit);

        void onFinished(RunSummary summary);

        void onLog(String level, String message);

        default void onEta(long etaMs, int inFlight) {
        }

        default void onAttempt(Attempt attempt) {
        }
    }

    /** One path attempt: either a measured run or a documented reason it could not run. */
    public static final class Attempt {
        public final NetworkPath path;
        public final String label;
        public final String state;
        public final String detail;
        public final RunSummary summary;

        public Attempt(NetworkPath path, String label, String state, String detail,
                       RunSummary summary) {
            this.path = path;
            this.label = label;
            this.state = state;
            this.detail = detail == null ? "" : detail;
            this.summary = summary;
        }

        public boolean measured() {
            return summary != null && !summary.isEmpty();
        }
    }

    private final Context appContext;
    private final DnsProber dnsProber;
    private final BenchmarkEngine engine;
    private final List<UnitResult> units = new ArrayList<>();
    private final List<RunSummary> runs = new ArrayList<>();
    private final List<Attempt> attempts = new ArrayList<>();

    private RunSummary summary;
    private ComparisonReport comparison;
    private BenchmarkConfig config;
    private NetworkFacts facts = NetworkFacts.unavailable("not scanned");
    private String requestedPath = "AUTO";
    private volatile boolean running;
    private volatile int completed;
    private volatile int total;
    private Ui ui;

    /** Retained instance keeps no Activity; a null context simply disables real path binding. */
    public RunController(Context appContext) {
        this(appContext, new DnsProber(), new ConnectProber(), null);
    }

    /**
     * Same controller and the same single benchmark loop, with the probers supplied by the
     * caller so the delivery of results can be observed without opening real sockets. A null
     * handshake falls back to the real TCP handshake.
     */
    public RunController(Context appContext, BenchmarkEngine.Prober prober,
                         BenchmarkEngine.EdgeProber edgeProber, TcpHandshake handshake) {
        this.appContext = appContext == null ? null : appContext.getApplicationContext();
        this.dnsProber = prober instanceof DnsProber ? (DnsProber) prober : null;
        this.engine = new BenchmarkEngine(prober, edgeProber,
                handshake == null ? TcpHandshake.real() : handshake);
    }

    public void attach(Ui ui) {
        this.ui = ui;
    }

    public void detach(Ui ui) {
        if (this.ui == ui) this.ui = null;
    }

    public boolean isRunning() {
        return running;
    }

    public int completed() {
        return completed;
    }

    public int total() {
        return total;
    }

    public RunSummary summary() {
        return summary;
    }

    public List<UnitResult> units() {
        synchronized (units) {
            return new ArrayList<>(units);
        }
    }

    public List<RunSummary> runs() {
        synchronized (runs) {
            return new ArrayList<>(runs);
        }
    }

    public List<Attempt> attempts() {
        synchronized (attempts) {
            return new ArrayList<>(attempts);
        }
    }

    public ComparisonReport comparison() {
        return comparison;
    }

    public BenchmarkConfig config() {
        return config;
    }

    public NetworkFacts facts() {
        return facts;
    }

    public String requestedPath() {
        return requestedPath;
    }

    /** Convenience overload: the path comes from the config. */
    public void start(BenchmarkConfig config, List<Resolver> resolvers, List<TargetService> targets) {
        start(config, config == null ? "AUTO" : config.path, resolvers, targets);
    }

    public synchronized void start(BenchmarkConfig baseConfig, String pathId,
                                   List<Resolver> resolvers, List<TargetService> targets) {
        if (running) return;
        summary = null;
        comparison = null;
        synchronized (units) {
            units.clear();
        }
        synchronized (runs) {
            runs.clear();
        }
        synchronized (attempts) {
            attempts.clear();
        }
        completed = 0;
        total = 0;
        running = true;
        requestedPath = pathId == null ? "AUTO" : pathId;
        NetworkPath requested = NetworkPath.fromId(requestedPath);
        List<NetworkPath> sequence = requested == NetworkPath.COMPARE
                ? Arrays.asList(NetworkPath.VPN, NetworkPath.DIRECT)
                : Collections.singletonList(requested);
        facts = appContext == null
                ? NetworkFacts.unavailable("no Android context")
                : NetworkScanner.scan(appContext);
        log("INFO", "network: " + facts.summary());
        runAttempt(baseConfig, sequence, 0, resolvers, targets, facts);
    }

    private void runAttempt(final BenchmarkConfig base, final List<NetworkPath> sequence,
                            final int index, final List<Resolver> resolvers,
                            final List<TargetService> targets, final NetworkFacts snapshot) {
        final NetworkPath path = sequence.get(index);
        String verifyHost = null;
        if (!targets.isEmpty() && !targets.get(0).hosts.isEmpty()) verifyHost = targets.get(0).primaryHost();
        final PathRoute route = appContext == null
                ? PathRoute.unavailable(path, "no Android context")
                : PathRoute.bind(appContext, snapshot, path, verifyHost, 443,
                Math.min(base.timeoutMs, 1500));
        log("INFO", "path " + path.id + " → " + route.label
                + (route.detail.isEmpty() ? "" : " · " + route.detail));

        if (!route.usable()) {
            Attempt blocked = new Attempt(path, route.label, route.state.name(), route.detail, null);
            synchronized (attempts) {
                attempts.add(blocked);
            }
            Ui currentUi = ui;
            if (currentUi != null) currentUi.onAttempt(blocked);
            log("WARN", path.id + " unavailable: " + route.detail
                    + " — no results are attributed to this path");
            advance(base, sequence, index, resolvers, targets, snapshot);
            return;
        }

        closeSockets();
        final BenchmarkConfig attemptConfig = base.withPath(path.id, route);
        config = attemptConfig;
        synchronized (units) {
            units.clear();
        }
        completed = 0;
        total = 0;
        try {
            engine.start(attemptConfig, resolvers, targets, new BenchmarkEngine.Listener() {
                @Override
                public void onLog(String level, String message) {
                    log(level, message);
                }

                @Override
                public void onProgress(int done, int all) {
                    completed = done;
                    total = all;
                    Ui currentUi = ui;
                    if (currentUi != null) currentUi.onProgress(done, all);
                }

                @Override
                public void onUnit(UnitResult unit) {
                    synchronized (units) {
                        units.add(unit);
                    }
                    Ui currentUi = ui;
                    if (currentUi != null) currentUi.onUnit(unit);
                }

                @Override
                public void onEta(long etaMs, int inFlight) {
                    Ui currentUi = ui;
                    if (currentUi != null) currentUi.onEta(etaMs, inFlight);
                }

                @Override
                public void onFinished(RunSummary result) {
                    route.release();
                    closeSockets();
                    Attempt attempt = new Attempt(path, route.label, route.state.name(),
                            route.detail, result);
                    synchronized (attempts) {
                        attempts.add(attempt);
                    }
                    synchronized (runs) {
                        if (result != null && !result.isEmpty()) runs.add(result);
                    }
                    if (result != null) summary = result;
                    Ui currentUi = ui;
                    if (currentUi != null) currentUi.onAttempt(attempt);
                    advance(base, sequence, index, resolvers, targets, snapshot);
                }
            });
        } catch (RuntimeException e) {
            route.release();
            log("ERROR", "could not start the " + path.id + " run: " + e.getMessage());
            advance(base, sequence, index, resolvers, targets, snapshot);
        }
    }

    private void advance(BenchmarkConfig base, List<NetworkPath> sequence, int index,
                         List<Resolver> resolvers, List<TargetService> targets,
                         NetworkFacts snapshot) {
        if (index + 1 < sequence.size()) {
            runAttempt(base, sequence, index + 1, resolvers, targets, snapshot);
            return;
        }
        finish(base, resolvers, targets);
    }

    private void finish(BenchmarkConfig base, List<Resolver> resolvers,
                        List<TargetService> targets) {
        List<Attempt> snapshot;
        synchronized (attempts) {
            snapshot = new ArrayList<>(attempts);
        }
        comparison = snapshot.size() == 2
                ? ComparisonReport.build(summaryFor(snapshot, NetworkPath.VPN),
                summaryFor(snapshot, NetworkPath.DIRECT), null)
                : null;
        if (summary == null) {
            StringBuilder reason = new StringBuilder();
            for (Attempt attempt : snapshot) {
                if (reason.length() > 0) reason.append("; ");
                reason.append(attempt.path.id).append(": ").append(attempt.label)
                        .append(attempt.detail.isEmpty() ? "" : " (" + attempt.detail + ")");
            }
            summary = new RunSummary(new ArrayList<UnitResult>(),
                    new ArrayList<com.onlyicing.dnsconsole.engine.EdgeResult>(), false,
                    System.currentTimeMillis(), 0, base, resolvers, targets,
                    requestedPath, reason.toString());
        }
        running = false;
        Ui currentUi = ui;
        if (currentUi != null) currentUi.onFinished(summary);
    }

    private static RunSummary summaryFor(List<Attempt> attempts, NetworkPath path) {
        for (Attempt attempt : attempts) {
            if (attempt.path == path) return attempt.summary;
        }
        return null;
    }

    public void cancel() {
        if (running) engine.cancel();
    }

    /** Stops new samples at the next sample boundary; the probe in flight finishes. */
    public void pause() {
        if (running) engine.pause();
    }

    public void resume() {
        if (running) engine.resume();
    }

    public boolean isPaused() {
        return engine.isPaused();
    }

    /** Only the real prober owns sockets; an injected test prober may own none. */
    private void closeSockets() {
        if (dnsProber != null) dnsProber.closeAll();
    }

    private void log(String level, String message) {
        LogBus.log(level, message);
        Ui currentUi = ui;
        if (currentUi != null) currentUi.onLog(level, message);
    }
}
