package com.onlyicing.dnsconsole.engine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A DNS discovery scan.
 *
 * <p>Phase 1 <b>screens</b> every candidate with a small number of real probes, so a
 * large range is cheap to explore. A candidate whose first probe failed is retried once
 * before it is written off: a single lost datagram is not evidence that a resolver is
 * dead. Phase 2 <b>deepens</b> every resolver that answered, up to the configured sample
 * count, and measures a TCP handshake to it. Results stream out after each probe, so the
 * table and ranking are live during the scan.</p>
 *
 * <p>Country detection runs on its own single thread, three repeats per resolver across
 * independent sources, and never blocks DNS probing. It is capped per scan and stops
 * with the scan.</p>
 *
 * <p>All work is bounded: {@code workers} probes at a time, a fixed candidate budget, a
 * fixed deep-test budget and a checkpoint written atomically as results arrive.</p>
 */
public final class ScanSession {

    /** Country detection during a scan is limited so it cannot outlast the scan itself. */
    public static final int COUNTRY_LOOKUP_LIMIT = 48;
    /** How long a finished scan waits for country lookups that are already running. */
    private static final long COUNTRY_DRAIN_MS = 8000;

    public interface Listener {
        void onLog(String level, String message);

        void onProgress(Progress progress);

        void onRow(ScreeningRow row);

        void onCountry(Resolver resolver, CountryVerdict verdict);

        void onFinished(Outcome outcome);
    }

    public enum Stage {SCREENED, DEEPENING, DONE, SKIPPED}

    public static final class Progress {
        public final String phase;
        public final int screened;
        public final int screenTotal;
        public final int deepDone;
        public final int deepTotal;
        public final int inFlight;
        public final long etaMs;
        public final boolean paused;
        public final boolean cancelled;

        Progress(String phase, int screened, int screenTotal, int deepDone, int deepTotal,
                 int inFlight, long etaMs, boolean paused, boolean cancelled) {
            this.phase = phase;
            this.screened = screened;
            this.screenTotal = screenTotal;
            this.deepDone = deepDone;
            this.deepTotal = deepTotal;
            this.inFlight = inFlight;
            this.etaMs = etaMs;
            this.paused = paused;
            this.cancelled = cancelled;
        }

        public String label() {
            if (cancelled) return "stopped";
            if (paused) return "paused · " + screened + "/" + screenTotal;
            if ("deep".equals(phase)) return "deep " + deepDone + "/" + deepTotal;
            return "screening " + screened + "/" + screenTotal;
        }
    }

    /** Immutable snapshot of one resolver during the scan. */
    public static final class ScreeningRow {
        public final Resolver resolver;
        public final List<Double> samples;
        public final int failures;
        public final int timeouts;
        public final int connectionFailures;
        public final int invalidReplies;
        public final boolean verified;
        public final String verifiedAddress;
        public final String verifyError;
        public final String lastError;
        public final double tcpMs;
        public final Stage stage;
        public final String note;
        public final CountryVerdict country;
        public final double median;
        public final double jitter;
        public final double p95;
        public final double successRate;

        ScreeningRow(Entry entry, CountryVerdict country, Stage stage, String note) {
            this.resolver = entry.resolver;
            this.samples = Collections.unmodifiableList(new ArrayList<>(entry.samples));
            this.failures = entry.failures;
            this.timeouts = entry.timeouts;
            this.connectionFailures = entry.connectionFailures;
            this.invalidReplies = entry.invalidReplies;
            this.verified = entry.verified;
            this.verifiedAddress = entry.verifiedAddress;
            this.verifyError = entry.verifyError;
            this.lastError = entry.lastError;
            this.tcpMs = entry.tcpMs;
            this.stage = stage;
            this.note = note == null ? "" : note;
            this.country = country;
            this.median = Stats.median(this.samples);
            this.jitter = Stats.jitter(this.samples);
            this.p95 = Stats.p95(this.samples);
            this.successRate = Stats.successRate(this.samples.size(),
                    this.samples.size() + this.failures);
        }

        public int attempts() {
            return samples.size() + failures;
        }

        public String countryLabel() {
            if (country != null && country.known()) {
                return country.countryCode + " · " + country.confidence.label();
            }
            return resolver.hasCountry() ? resolver.countryLabel() : "unknown";
        }
    }

    /** A row for a resolver that was only geo-located, with no probe samples. */
    public static ScreeningRow countryOnly(Resolver resolver, CountryVerdict verdict) {
        Entry entry = new Entry(new DiscoveryPlanner.Candidate(resolver,
                verdict == null ? null : verdict.countryCode, "manual", null));
        entry.country = verdict;
        entry.stage = Stage.SCREENED;
        entry.note = "country only";
        return new ScreeningRow(entry, verdict, Stage.SCREENED, "country only");
    }

    public static final class Outcome {
        public final DiscoverySpec spec;
        public final TargetService target;
        public final List<ScreeningRow> rows;
        public final List<ResultRow> ranked;
        public final List<Resolver> discovered;
        public final boolean cancelled;
        public final long durationMs;
        public final long pausedMs;
        public final int screened;
        public final int answered;
        public final int deepened;
        public final int skipped;
        public final int failed;
        public final int tcpMeasured;
        public final int countriesDetected;
        public final List<String> notes;
        public final String planNote;

        Outcome(DiscoverySpec spec, TargetService target, List<ScreeningRow> rows,
                List<ResultRow> ranked, List<Resolver> discovered, boolean cancelled,
                long durationMs, long pausedMs, int screened, int answered, int deepened,
                int skipped, int failed, int tcpMeasured, int countriesDetected,
                List<String> notes, String planNote) {
            this.spec = spec;
            this.target = target;
            this.rows = Collections.unmodifiableList(rows);
            this.ranked = Collections.unmodifiableList(ranked);
            this.discovered = Collections.unmodifiableList(discovered);
            this.cancelled = cancelled;
            this.durationMs = durationMs;
            this.pausedMs = pausedMs;
            this.screened = screened;
            this.answered = answered;
            this.deepened = deepened;
            this.skipped = skipped;
            this.failed = failed;
            this.tcpMeasured = tcpMeasured;
            this.countriesDetected = countriesDetected;
            this.notes = Collections.unmodifiableList(notes);
            this.planNote = planNote == null ? "" : planNote;
        }

        public String summary() {
            return (cancelled ? "stopped · " : "")
                    + screened + " screened · " + answered + " answered · " + deepened
                    + " deepened · " + skipped + " skipped · " + failed + " failed · "
                    + (durationMs / 1000.0) + " s";
        }

        public String csv() {
            StringBuilder sb = new StringBuilder();
            sb.append("resolver,address,country,country_confidence,samples,attempts,median_ms,")
                    .append("jitter_ms,p95_ms,success_pct,tcp_ms,verified,stage,note\n");
            for (ScreeningRow row : rows) {
                String code = row.country != null
                        ? (row.country.displayCode(System.currentTimeMillis()) == null ? ""
                        : row.country.displayCode(System.currentTimeMillis()))
                        : (row.resolver.countryCode == null ? "" : row.resolver.countryCode);
                String confidence = row.country != null ? row.country.confidence.label()
                        : row.resolver.countryConfidence;
                sb.append(csv(row.resolver.name)).append(',')
                        .append(csv(row.resolver.address)).append(',')
                        .append(csv(code)).append(',')
                        .append(csv(confidence)).append(',')
                        .append(row.samples.size()).append(',')
                        .append(row.attempts()).append(',')
                        .append(fmt(row.median)).append(',')
                        .append(fmt(row.jitter)).append(',')
                        .append(fmt(row.p95)).append(',')
                        .append(fmt(row.successRate * 100)).append(',')
                        .append(row.tcpMs > 0 ? fmt(row.tcpMs) : "").append(',')
                        .append(row.verified ? "yes" : "no").append(',')
                        .append(row.stage.name().toLowerCase(Locale.ROOT)).append(',')
                        .append(csv(row.note)).append('\n');
            }
            return sb.toString();
        }

        private static String csv(String value) {
            String clean = value == null ? "" : value;
            return clean.indexOf(',') >= 0 || clean.indexOf('"') >= 0
                    ? '"' + clean.replace("\"", "\"\"") + '"' : clean;
        }

        private static String fmt(double value) {
            return String.format(Locale.US, "%.1f", value);
        }
    }

    private final BenchmarkEngine.Prober prober;
    private final TcpHandshake handshake;
    private final CountryDetector detector;
    private final CountryDirectory directory;
    private final ScanCheckpoint checkpoint;
    private final ScanControl control;

    private final Object lock = new Object();
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String, DiscoveryPlanner.Candidate> candidates = new LinkedHashMap<>();
    private final List<String> notes = Collections.synchronizedList(new ArrayList<String>());
    private final AtomicInteger inFlight = new AtomicInteger();

    private volatile boolean running;
    private volatile ExecutorService pool;
    private volatile ExecutorService detectorPool;
    private volatile DiscoverySpec spec;
    private volatile TargetService target;
    private volatile Listener listener;
    private volatile BenchmarkConfig probeConfig;
    private volatile long beganAt;
    private volatile long lastCheckpointAt;
    private volatile int probesDone;
    private volatile int screenedCount;
    private volatile int deepTotal;
    private volatile int deepDone;

    public ScanSession(BenchmarkEngine.Prober prober, TcpHandshake handshake,
                       CountryDetector detector, CountryDirectory directory,
                       ScanCheckpoint checkpoint) {
        if (prober == null) throw new IllegalArgumentException("prober required");
        this.prober = prober;
        this.handshake = handshake;
        this.detector = detector;
        this.directory = directory;
        this.checkpoint = checkpoint;
        this.control = new ScanControl();
    }

    /** Production wiring: real sockets, real TCP handshakes, three HTTP geo sources. */
    public static ScanSession defaults(DnsProber prober, CountryDirectory directory,
                                       ScanCheckpoint checkpoint) {
        return new ScanSession(prober, TcpHandshake.real(), new CountryDetector(), directory,
                checkpoint);
    }

    public boolean isRunning() {
        return running;
    }

    public ScanControl control() {
        return control;
    }

    public void pause() {
        control.pause();
        log("INFO", "scan paused");
    }

    public void resume() {
        control.resume();
        log("INFO", "scan resumed");
    }

    /** Stops now: no new probes, open sockets closed, completed measurements kept. */
    public void cancel() {
        control.cancel();
        if (prober instanceof Abortable) ((Abortable) prober).abort();
        ExecutorService p = pool;
        if (p != null) p.shutdownNow();
        ExecutorService d = detectorPool;
        if (d != null) d.shutdownNow();
        log("WARN", "scan stopped by user");
    }

    public void start(DiscoverySpec spec, TargetService target, BenchmarkConfig base,
                      final Listener listener) {
        if (running) throw new IllegalStateException("a scan is already running");
        if (target == null || target.hosts.isEmpty()) {
            throw new IllegalArgumentException("a target host is required");
        }
        this.spec = spec;
        this.target = target;
        this.listener = listener;
        this.probeConfig = base == null
                ? new BenchmarkConfig(false, spec.deepSamples, 1500,
                BenchmarkConfig.DEFAULT_WORKERS, false)
                : base;
        this.running = true;
        this.beganAt = System.currentTimeMillis();
        this.probesDone = 0;
        this.screenedCount = 0;
        this.deepDone = 0;
        this.deepTotal = 0;
        this.lastCheckpointAt = 0;
        synchronized (lock) {
            entries.clear();
            candidates.clear();
        }
        notes.clear();
        if (prober instanceof Abortable) ((Abortable) prober).reset();

        ThreadFactory factory = new ThreadFactory() {
            private int next;

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "dns-screen-" + (++next));
                t.setDaemon(true);
                return t;
            }
        };
        pool = Executors.newFixedThreadPool(probeConfig.workers, factory);
        // Two country threads: detection never shares the probe pool, and two resolvers can
        // be geo-located at once so a slow provider cannot starve the whole country column.
        detectorPool = Executors.newFixedThreadPool(2, new ThreadFactory() {
            private int next;

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "dns-country-" + (++next));
                t.setDaemon(true);
                return t;
            }
        });
        if (detector != null) detector.reset();
        if (!spec.detectCountries) {
            log("INFO", "country detection is off for this scan (the toggle in the discovery dialog)");
        }
        Thread coordinator = new Thread(new Runnable() {
            @Override
            public void run() {
                runScan();
            }
        }, "dns-scan");
        coordinator.setDaemon(true);
        coordinator.start();
    }

    // ------------------------------------------------------------------- phases

    private void runScan() {
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, directory);
        notes.addAll(plan.notes);
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) {
            candidates.put(candidate.key(), candidate);
            synchronized (lock) {
                entries.put(candidate.key(), new Entry(candidate));
            }
        }
        restoreCheckpoint();
        String planNote = plan.candidates.size() + " candidates · " + plan.excluded
                + " excluded · " + plan.duplicates + " duplicates";
        if (plan.candidates.isEmpty()) {
            notes.add("no candidates: add a range or choose a country");
            finish(planNote);
            return;
        }
        log("INFO", "discovery started · " + spec.describe() + " · " + planNote
                + " · target " + target.name + " (" + target.primaryHost() + ")");
        try {
            // Phase 1: screen every candidate with a small number of real probes.
            List<Future<?>> futures = new ArrayList<>();
            for (final DiscoveryPlanner.Candidate candidate : plan.candidates) {
                if (control.isCancelled()) break;
                Entry entry;
                synchronized (lock) {
                    entry = entries.get(candidate.key());
                }
                if (entry == null || entry.stage == Stage.DONE) {
                    screenedCount++;
                    continue;
                }
                submit(futures, new Runnable() {
                    @Override
                    public void run() {
                        screen(candidate);
                    }
                });
            }
            emitProgress("screening");
            awaitAll(futures);
            emitProgress("screening");

            // Phase 2: deepen every candidate that answered. A poor first sample only means
            // the resolver needs more evidence, not that it is dropped.
            if (!control.isCancelled()) {
                List<Entry> deep = chooseDeep(plan.candidates.size());
                deepTotal = deep.size();
                emitProgress("deep");
                futures = new ArrayList<>();
                for (final Entry entry : deep) {
                    if (control.isCancelled()) break;
                    submit(futures, new Runnable() {
                        @Override
                        public void run() {
                            deepen(entry);
                        }
                    });
                }
                awaitAll(futures);
            }
        } catch (Throwable t) {
            notes.add("scan stopped with an error: " + t);
            log("ERROR", "scan failed: " + t);
        } finally {
            ExecutorService d = detectorPool;
            if (d != null) {
                d.shutdown();
                boolean drained = false;
                try {
                    drained = d.awaitTermination(COUNTRY_DRAIN_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (!drained) {
                    // Detections still queued are abandoned, but everything already recorded in
                    // the directory and on the resolver stays: a stop never loses finished work.
                    d.shutdownNow();
                    if (detector != null) detector.cancel();
                    log("WARN", "country detection stopped with lookups still pending · "
                            + directorySize() + " verdicts kept");
                } else {
                    log("DEBUG", "country detection finished · " + directorySize()
                            + " verdicts recorded");
                }
            }
            ExecutorService p = pool;
            if (p != null) p.shutdownNow();
            if (prober instanceof Abortable) ((Abortable) prober).closeAll();
            finish(planNote);
        }
    }

    private void submit(List<Future<?>> futures, Runnable task) {
        ExecutorService p = pool;
        if (p == null || p.isShutdown()) return;
        try {
            futures.add(p.submit(task));
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // The scan was stopped while this batch was being submitted.
        }
    }

    private void screen(DiscoveryPlanner.Candidate candidate) {
        if (!control.await()) return;
        Entry entry;
        synchronized (lock) {
            entry = entries.get(candidate.key());
        }
        if (entry == null) return;
        if (entry.stage == Stage.DONE) return;
        inFlight.incrementAndGet();
        try {
            if (!entry.verified && entry.samples.isEmpty()) {
                ProbeOutcome verify = prober.probe(entry.resolver, target.primaryHost(), false, probeConfig);
                probesDone++;
                synchronized (lock) {
                    entry.recordVerify(verify);
                }
            }
            int targetSamples = Math.min(spec.screenSamples, spec.deepSamples);
            for (int i = 0; i < targetSamples; i++) {
                if (!control.await()) return;
                probeOnce(entry, true);
            }
            if (entry.sampleCount() == 0 && !control.isCancelled()) {
                // One retry: a single lost datagram must not eliminate a working resolver.
                if (!control.sleep(120)) return;
                synchronized (lock) {
                    entry.note = "retried after an empty first probe";
                }
                probeOnce(entry, true);
            }
            synchronized (lock) {
                entry.stage = entry.sampleCount() > 0 ? Stage.SCREENED : Stage.SKIPPED;
                if (entry.stage == Stage.SKIPPED) {
                    entry.note = entry.dominantFailure() == null
                            ? "no reply to " + (targetSamples + 1) + " probes"
                            : entry.dominantFailure() + " on every probe";
                }
            }
            screenedCount++;
            emitRow(entry, entry.stage, entry.note);
            emitProgress("screening");
            persist(false);
            scheduleCountryDetection(entry);
        } catch (RuntimeException e) {
            log("ERROR", "screening " + entry.resolver.address + " failed: " + e);
        } finally {
            inFlight.decrementAndGet();
        }
    }

    private void deepen(Entry entry) {
        if (!control.await()) return;
        inFlight.incrementAndGet();
        try {
            synchronized (lock) {
                entry.stage = Stage.DEEPENING;
            }
            emitRow(entry, Stage.DEEPENING, "deep testing");
            int remaining = spec.deepSamples - entry.sampleCount();
            for (int i = 0; i < remaining; i++) {
                if (!control.await()) return;
                if (entry.sampleCount() > 0) control.sleep(Math.max(5, BenchmarkConfig.MIN_RESOLVER_INTERVAL_MS));
                probeOnce(entry, true);
                emitRow(entry, Stage.DEEPENING, "deep " + entry.sampleCount() + "/" + spec.deepSamples);
            }
            if (handshake != null && control.await()) {
                double tcp = handshake.medianMillis(entry.resolver.address, DnsProber.DNS_PORT,
                        Math.min(probeConfig.timeoutMs, 900));
                if (tcp > 0) {
                    synchronized (lock) {
                        entry.tcpMs = tcp;
                    }
                }
            }
            synchronized (lock) {
                entry.stage = Stage.DONE;
            }
            deepDone++;
            emitRow(entry, Stage.DONE, "done");
            persist(false);
            emitProgress("deep");
        } finally {
            inFlight.decrementAndGet();
        }
    }

    private void probeOnce(Entry entry, boolean cacheBust) {
        if (!control.await()) return;
        ProbeOutcome outcome;
        try {
            outcome = prober.probe(entry.resolver, target.primaryHost(), cacheBust, probeConfig);
        } catch (RuntimeException e) {
            outcome = ProbeOutcome.fail(String.valueOf(e.getMessage()));
        }
        probesDone++;
        synchronized (lock) {
            entry.record(outcome);
        }
    }

    private List<Entry> chooseDeep(int poolSize) {
        final List<Entry> answered = new ArrayList<>();
        final Map<Entry, Double> medians = new LinkedHashMap<>();
        synchronized (lock) {
            for (Entry entry : entries.values()) {
                if (entry.stage == Stage.DONE || entry.sampleCount() > 0) {
                    answered.add(entry);
                    medians.put(entry, entry.sampleCount() == 0
                            ? Double.MAX_VALUE : Stats.median(entry.samples));
                }
            }
        }
        Collections.sort(answered, (a, b) -> {
            int c = Double.compare(medians.get(a), medians.get(b));
            return c != 0 ? c : a.resolver.address.compareTo(b.resolver.address);
        });
        if (answered.size() > spec.maxResolvers) {
            notes.add("deep phase capped at " + spec.maxResolvers + " answered resolvers");
            return new ArrayList<>(answered.subList(0, spec.maxResolvers));
        }
        return answered;
    }

    /**
     * Queues a country lookup for a resolver that actually answered. Dead candidates are
     * skipped on purpose: there is no country to find for an address that never replied,
     * and those lookups used to consume the whole detection budget.
     */
    private void scheduleCountryDetection(final Entry entry) {
        if (!spec.detectCountries || detector == null) return;
        if (entry.stage == Stage.SKIPPED || entry.sampleCount() == 0) return;
        final ExecutorService d = detectorPool;
        if (d == null || d.isShutdown()) return;
        int scheduled;
        synchronized (lock) {
            scheduled = 0;
            for (Entry e : entries.values()) if (e.countryScheduled) scheduled++;
            if (entry.countryScheduled || scheduled >= COUNTRY_LOOKUP_LIMIT) return;
            if (entry.country != null && entry.country.known()) return;
            entry.countryScheduled = true;
        }
        if (scheduled == COUNTRY_LOOKUP_LIMIT - 1) {
            log("INFO", "country detection capped at " + COUNTRY_LOOKUP_LIMIT
                    + " resolvers for this scan");
        }
        try {
            d.submit(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (control.isCancelled()) return;
                        CountryVerdict verdict = detector.detect(entry.resolver);
                        directory.put(verdict);
                        synchronized (lock) {
                            entry.country = verdict;
                            CountryDirectory.applyTo(entry.resolver, verdict,
                                    System.currentTimeMillis());
                        }
                        Listener l = listener;
                        if (l != null) l.onCountry(entry.resolver, verdict);
                        emitRow(entry, entry.stage, entry.note);
                    } catch (RuntimeException e) {
                        log("WARN", "country detection failed for " + entry.resolver.address
                                + ": " + e);
                    }
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // The scan finished between scheduling and submitting: nothing to record.
        }
    }

    private int directorySize() {
        return directory == null ? 0 : directory.size();
    }

    private void awaitAll(List<Future<?>> futures) {
        for (Future<?> future : futures) {
            while (true) {
                if (control.isCancelled()) return;
                try {
                    future.get(150, TimeUnit.MILLISECONDS);
                    break;
                } catch (java.util.concurrent.TimeoutException e) {
                    // still probing; re-check the cancel flag
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (ExecutionException | java.util.concurrent.CancellationException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    log("ERROR", "scan task failed: " + cause);
                    break;
                }
            }
        }
    }

    private void finish(String planNote) {
        if (!running && listener == null) return;
        running = false;
        List<ScreeningRow> rows = new ArrayList<>();
        List<Resolver> discovered = new ArrayList<>();
        List<ResultRow> ranked = new ArrayList<>();
        int answered = 0;
        int skipped = 0;
        int tcpMeasured = 0;
        int countries = 0;
        synchronized (lock) {
            for (Entry entry : entries.values()) {
                if (entry.sampleCount() > 0) answered++;
                if (entry.stage == Stage.SKIPPED) skipped++;
                if (entry.tcpMs > 0) tcpMeasured++;
                if (entry.country != null && entry.country.known()) countries++;
                rows.add(new ScreeningRow(entry, entry.country, entry.stage, entry.note));
            }
        }
        Collections.sort(rows, (a, b) -> {
            int c = Double.compare(a.median, b.median);
            if (c != 0) return c;
            return a.resolver.address.compareTo(b.resolver.address);
        });
        for (ScreeningRow row : rows) {
            if (row.samples.isEmpty()) continue;
            UnitResult unit = new UnitResult(row.resolver, target, target.primaryHost(),
                    row.samples, row.failures, new ArrayList<String>(), row.verified,
                    row.verifiedAddress, row.verifyError, row.timeouts, row.connectionFailures,
                    row.invalidReplies);
            ResultRow result = ResultRow.aggregate(Collections.singletonList(unit));
            result.tcpMs = row.tcpMs;
            ranked.add(result);
            if (row.samples.size() >= Ranking.MIN_SAMPLES && row.successRate >= 0.5) {
                discovered.add(row.resolver);
            }
        }
        String conditions = spec.mode.label() + " · screening " + spec.screenSamples
                + " probes, deep " + spec.deepSamples + " samples · target " + target.primaryHost();
        ranked = Ranking.rank(ranked, RankProfile.FASTEST,
                RankProfile.defaultWeights(RankProfile.FASTEST), conditions);
        long duration = System.currentTimeMillis() - beganAt;
        Outcome outcome = new Outcome(spec, target, rows, ranked, discovered,
                control.isCancelled(), duration, control.pausedMillis(), screenedCount,
                answered, deepDone, skipped, Math.max(0, screenedCount - answered),
                tcpMeasured, countries, new ArrayList<>(notes), planNote);
        persist(true);
        log(control.isCancelled() ? "WARN" : "INFO", "discovery " + outcome.summary());
        Listener l = listener;
        if (l != null) {
            l.onProgress(new Progress("done", screenedCount, screenedCount, deepDone, deepTotal,
                    0, 0, false, control.isCancelled()));
            l.onFinished(outcome);
        }
    }

    // -------------------------------------------------------------- checkpoint

    private void persist(boolean force) {
        if (checkpoint == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastCheckpointAt < 500) return;
        lastCheckpointAt = now;
        try {
            JSONObject state = new JSONObject();
            state.put("signature", spec.signature(target.key));
            state.put("host", target.primaryHost());
            state.put("at", now);
            state.put("cancelled", control.isCancelled());
            JSONArray array = new JSONArray();
            synchronized (lock) {
                for (Entry entry : entries.values()) {
                    if (entry.samples.isEmpty() && entry.failures == 0) continue;
                    JSONObject item = new JSONObject();
                    item.put("address", entry.resolver.address);
                    item.put("name", entry.resolver.name);
                    item.put("provider", entry.resolver.provider);
                    JSONArray samples = new JSONArray();
                    for (double value : entry.samples) samples.put(Math.round(value * 100.0) / 100.0);
                    item.put("samples", samples);
                    item.put("failures", entry.failures);
                    item.put("timeouts", entry.timeouts);
                    item.put("conn", entry.connectionFailures);
                    item.put("invalid", entry.invalidReplies);
                    item.put("verified", entry.verified);
                    if (entry.verifiedAddress != null) item.put("address_ok", entry.verifiedAddress);
                    if (entry.verifyError != null) item.put("verify_error", entry.verifyError);
                    item.put("tcp", entry.tcpMs);
                    item.put("stage", entry.stage.name());
                    if (entry.country != null) item.put("country", entry.country.toJson());
                    array.put(item);
                }
            }
            state.put("entries", array);
            checkpoint.save(state.toString());
        } catch (Exception e) {
            log("DEBUG", "checkpoint not written: " + e);
        }
    }

    private void restoreCheckpoint() {
        if (checkpoint == null || !spec.resume) return;
        String raw = checkpoint.load();
        if (raw == null) return;
        try {
            JSONObject state = new JSONObject(raw);
            if (!spec.signature(target.key).equals(state.optString("signature"))) {
                log("DEBUG", "checkpoint ignored: it belongs to another plan");
                return;
            }
            JSONArray array = state.optJSONArray("entries");
            if (array == null) return;
            int restored = 0;
            synchronized (lock) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item == null) continue;
                    String address = item.optString("address");
                    DiscoveryPlanner.Candidate candidate = candidates.get(address.toLowerCase(Locale.ROOT));
                    if (candidate == null) continue;
                    Entry entry = entries.get(candidate.key());
                    if (entry == null) continue;
                    JSONArray samples = item.optJSONArray("samples");
                    if (samples != null) {
                        for (int s = 0; s < samples.length(); s++) {
                            entry.samples.add(samples.optDouble(s));
                        }
                    }
                    entry.failures = item.optInt("failures");
                    entry.timeouts = item.optInt("timeouts");
                    entry.connectionFailures = item.optInt("conn");
                    entry.invalidReplies = item.optInt("invalid");
                    entry.verified = item.optBoolean("verified");
                    entry.verifiedAddress = item.optString("address_ok", null);
                    entry.verifyError = item.optString("verify_error", null);
                    entry.tcpMs = item.optDouble("tcp", 0);
                    CountryVerdict verdict = CountryVerdict.fromJson(item.optJSONObject("country"));
                    if (verdict != null) {
                        entry.country = verdict;
                        CountryDirectory.applyTo(entry.resolver, verdict,
                                System.currentTimeMillis());
                    }
                    if (entry.sampleCount() >= spec.deepSamples) entry.stage = Stage.DONE;
                    else if (entry.sampleCount() > 0) entry.stage = Stage.SCREENED;
                    restored++;
                }
            }
            if (restored > 0) {
                notes.add("resumed " + restored + " resolvers from the last checkpoint");
                log("INFO", "resumed " + restored + " resolvers from a previous scan");
            }
        } catch (Exception e) {
            log("DEBUG", "checkpoint could not be restored: " + e);
        }
    }

    // ---------------------------------------------------------------- plumbing

    private void emitRow(Entry entry, Stage stage, String note) {
        Listener l = listener;
        if (l == null) return;
        ScreeningRow row;
        synchronized (lock) {
            row = new ScreeningRow(entry, entry.country, stage, note);
        }
        l.onRow(row);
    }

    private void emitProgress(String phase) {
        Listener l = listener;
        if (l == null) return;
        long elapsed = System.currentTimeMillis() - beganAt - control.pausedMillis();
        long eta = 0;
        if (probesDone > 0 && "deep".equals(phase)) {
            long remainingProbes = (long) Math.max(0,
                    (deepTotal - deepDone) * Math.max(1, spec.deepSamples));
            eta = (long) ((double) elapsed / Math.max(1, probesDone) * remainingProbes);
        }
        l.onProgress(new Progress(phase, screenedCount, screenedCount, deepDone, deepTotal,
                inFlight.get(), eta, control.isPaused(), control.isCancelled()));
    }

    private void log(String level, String message) {
        Listener l = listener;
        if (l != null) l.onLog(level, message);
    }

    private static final class Entry {
        final Resolver resolver;
        final List<Double> samples = new ArrayList<>();
        int failures;
        int timeouts;
        int connectionFailures;
        int invalidReplies;
        boolean verified;
        String verifiedAddress;
        String verifyError;
        String lastError;
        double tcpMs;
        Stage stage = Stage.SCREENED;
        String note = "";
        CountryVerdict country;
        boolean countryScheduled;

        Entry(DiscoveryPlanner.Candidate candidate) {
            this.resolver = candidate.resolver;
        }

        int sampleCount() {
            return samples.size();
        }

        void recordVerify(ProbeOutcome outcome) {
            if (outcome.ok && outcome.address != null) {
                verified = true;
                verifiedAddress = outcome.address;
            } else if (outcome.ok) {
                verifyError = DnsMessage.rcodeName(outcome.rcode) + " (no address)";
            } else {
                verifyError = outcome.error == null ? "no answer" : outcome.error;
            }
            if (!outcome.ok) lastError = verifyError;
        }

        void record(ProbeOutcome outcome) {
            if (outcome.ok) {
                samples.add(outcome.ms);
                if (outcome.address != null && verifiedAddress == null) {
                    verified = true;
                    verifiedAddress = outcome.address;
                }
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
                lastError = outcome.error == null ? outcome.kindLabel() : outcome.error;
            }
        }

        String dominantFailure() {
            if (failures == 0) return null;
            if (timeouts >= connectionFailures && timeouts >= invalidReplies) return "timeout";
            if (connectionFailures >= invalidReplies) return "connection failure";
            return "invalid response";
        }
    }
}
