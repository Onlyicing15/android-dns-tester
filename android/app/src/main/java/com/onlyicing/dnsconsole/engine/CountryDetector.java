package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Country detection with three repeats per resolver across independent sources.
 *
 * <p>The result records every single lookup, so the UI can show exactly what happened
 * instead of a single confident-looking flag. Consistency is derived from the raw
 * answers: unanimous, majority, disagreement or unavailable, and confidence is capped
 * by how much independent evidence exists. A resolver is never labelled with a country
 * when no source answered.</p>
 *
 * <p>Detection is bounded in wall-clock time: the sources of one repeat are queried in
 * parallel, every lookup has a hard timeout, and a whole resolver has a budget
 * ({@link #DEFAULT_BUDGET_MS}). The budget exists because three providers × three
 * repeats on a lossy mobile path used to take longer than the scan that requested it, so
 * results were thrown away when the scan's executor was shut down. When the budget runs
 * out the verdict is marked truncated rather than pretending the repeats happened.</p>
 *
 * <p>Every step is logged through {@link LogBus}: start, each source answer or classified
 * failure, and the completion line with country, confidence and agreement.</p>
 */
public final class CountryDetector {

    public static final int DEFAULT_REPEATS = 3;
    /** Wall-clock ceiling for one resolver: three parallel repeats, plus pauses. */
    public static final long DEFAULT_BUDGET_MS = 15000;
    private static final long MIN_REMAINING_MS = 300;

    /** Injected so unit tests never sleep. */
    public interface Sleeper {
        void sleep(long ms);
    }

    private final List<GeoSource> sources;
    private final int repeats;
    private final long pauseMs;
    private final long budgetMs;
    private final Sleeper sleeper;
    private final ExecutorService workers;
    private volatile boolean cancelled;

    public CountryDetector() {
        this(HttpGeoSource.defaults(), DEFAULT_REPEATS, 150, DEFAULT_BUDGET_MS, sleepingSleeper());
    }

    public CountryDetector(List<GeoSource> sources, int repeats, long pauseMs, Sleeper sleeper) {
        this(sources, repeats, pauseMs, DEFAULT_BUDGET_MS, sleeper);
    }

    public CountryDetector(List<GeoSource> sources, int repeats, long pauseMs, long budgetMs,
                           Sleeper sleeper) {
        this.sources = new ArrayList<>(sources);
        this.repeats = Math.max(1, repeats);
        this.pauseMs = Math.max(0, pauseMs);
        this.budgetMs = budgetMs <= 0 ? DEFAULT_BUDGET_MS : budgetMs;
        this.sleeper = sleeper == null ? new Sleeper() {
            @Override
            public void sleep(long ms) {
            }
        } : sleeper;
        this.workers = Executors.newCachedThreadPool(new ThreadFactory() {
            private int next;

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "dns-geo-" + (++next));
                t.setDaemon(true);
                return t;
            }
        });
    }

    private static Sleeper sleepingSleeper() {
        return new Sleeper() {
            @Override
            public void sleep(long ms) {
                try {
                    Thread.sleep(ms);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
    }

    public int repeats() {
        return repeats;
    }

    public long budgetMs() {
        return budgetMs;
    }

    public List<String> sourceIds() {
        List<String> out = new ArrayList<>();
        for (GeoSource source : sources) out.add(source.id());
        return out;
    }

    public boolean isCancelled() {
        return cancelled;
    }

    /** Stops the current and any later detection until {@link #reset()}. */
    public void cancel() {
        cancelled = true;
        HttpGeoSource.abortPending();
    }

    /** Prepares the detector for a new batch of resolvers. */
    public void reset() {
        cancelled = false;
        HttpGeoSource.resetAbort();
    }

    public void close() {
        cancel();
        workers.shutdownNow();
    }

    public CountryVerdict detect(Resolver resolver) {
        return resolver == null ? CountryVerdict.unknown("", "no resolver")
                : detectAddress(resolver.address);
    }

    public CountryVerdict detectAddress(String rawAddress) {
        String address = IpRange.normalizeAddress(rawAddress);
        if (address == null) {
            String verdictAddress = rawAddress == null ? "" : rawAddress;
            LogBus.log("DEBUG", "country detect · " + verdictAddress + " · skipped (not an IP literal)");
            return CountryVerdict.unknown(verdictAddress, "not an IPv4/IPv6 literal");
        }
        List<CountryVerdict.Attempt> attempts = new ArrayList<>();
        if (cancelled) {
            attempts.add(new CountryVerdict.Attempt(0, "none", null, false, "detection cancelled",
                    GeoSource.Kind.CANCELLED));
            return CountryVerdict.cancelled(address, attempts, repeats);
        }
        long began = System.currentTimeMillis();
        long deadline = began + budgetMs;
        LogBus.log("DEBUG", "country detect · " + address + " · " + sources.size() + " sources × "
                + repeats + " repeats · budget " + budgetMs + " ms");
        boolean truncated = false;
        for (int repeat = 0; repeat < repeats; repeat++) {
            if (cancelled) {
                truncated = true;
                break;
            }
            long remaining = deadline - System.currentTimeMillis();
            if (remaining < MIN_REMAINING_MS) {
                truncated = true;
                break;
            }
            GeoSource.GeoAnswer[] answers = lookupAll(address, repeat, attempts, deadline);
            for (int i = 0; i < sources.size(); i++) {
                GeoSource.GeoAnswer answer = answers[i];
                attempts.add(new CountryVerdict.Attempt(repeat, sources.get(i).id(),
                        answer.countryCode, answer.ok, answer.detail, answer.kind));
                if (answer.ok) {
                    LogBus.log("DEBUG", "country source · " + address + " · " + answer.source
                            + " · " + answer.countryCode);
                } else {
                    LogBus.log("DEBUG", "country source · " + address + " · " + answer.source
                            + " · " + CountryVerdict.kindLabel(answer.kind)
                            + (answer.detail.isEmpty() ? "" : " (" + answer.detail + ")"));
                }
            }
            if (repeat + 1 < repeats && pauseMs > 0 && !cancelled) sleeper.sleep(pauseMs);
        }
        if (cancelled) {
            CountryVerdict verdict = CountryVerdict.cancelled(address, attempts, repeats);
            LogBus.log("WARN", "country detect · " + address + " · cancelled after "
                    + verdict.attemptedCount() + " lookups");
            return verdict;
        }

        CountryVerdict verdict = summarise(address, attempts, truncated);
        String line = "country detect · " + address + " → " + verdict.label()
                + " · " + verdict.outcome()
                + " · " + verdict.okCount() + "/" + verdict.attemptedCount() + " lookups"
                + " · " + verdict.sourcesAnswered.size() + "/" + sources.size() + " sources"
                + (verdict.truncated ? " · budget reached" : "");
        String failures = verdict.failureDetail();
        if (verdict.known()) {
            LogBus.log("INFO", line + (failures.isEmpty() ? "" : " · " + failures));
        } else {
            LogBus.log("WARN", line + (failures.isEmpty() ? "" : " · " + failures));
        }
        return verdict;
    }

    /** Runs every source of one repeat in parallel and waits no longer than the deadline. */
    private GeoSource.GeoAnswer[] lookupAll(String address, int repeat,
                                            List<CountryVerdict.Attempt> attempts, long deadline) {
        GeoSource.GeoAnswer[] answers = new GeoSource.GeoAnswer[sources.size()];
        List<Future<GeoSource.GeoAnswer>> futures = new ArrayList<>();
        for (final GeoSource source : sources) {
            final String id = source.id();
            if (cancelled) {
                answers[futures.size()] = GeoSource.GeoAnswer.unavailable(id,
                        GeoSource.Kind.CANCELLED, "detection cancelled");
                futures.add(null);
                continue;
            }
            try {
                futures.add(workers.submit(new Callable<GeoSource.GeoAnswer>() {
                    @Override
                    public GeoSource.GeoAnswer call() {
                        try {
                            GeoSource.GeoAnswer answer = source.lookup(address);
                            return answer == null
                                    ? GeoSource.GeoAnswer.unavailable(id, GeoSource.Kind.ERROR,
                                    "no answer") : answer;
                        } catch (Throwable t) {
                            return GeoSource.GeoAnswer.unavailable(id, GeoSource.Kind.ERROR,
                                    t.getMessage() == null ? t.getClass().getSimpleName()
                                            : t.getMessage());
                        }
                    }
                }));
            } catch (java.util.concurrent.RejectedExecutionException e) {
                answers[futures.size()] = GeoSource.GeoAnswer.unavailable(id,
                        GeoSource.Kind.CANCELLED, "detector closed");
                futures.add(null);
            }
        }
        for (int i = 0; i < sources.size(); i++) {
            if (answers[i] != null) continue;
            Future<GeoSource.GeoAnswer> future = futures.get(i);
            if (future == null) continue;
            long wait = Math.min(deadline - System.currentTimeMillis(),
                    HttpGeoSource.LOOKUP_WORST_CASE_MS + 500);
            if (wait < MIN_REMAINING_MS) {
                future.cancel(true);
                answers[i] = GeoSource.GeoAnswer.unavailable(sources.get(i).id(),
                        cancelled ? GeoSource.Kind.CANCELLED : GeoSource.Kind.TIMEOUT,
                        cancelled ? "detection cancelled" : "resolver budget spent");
                continue;
            }
            try {
                answers[i] = future.get(wait, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                future.cancel(true);
                answers[i] = GeoSource.GeoAnswer.unavailable(sources.get(i).id(),
                        GeoSource.Kind.TIMEOUT, "no answer within " + wait + " ms");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                future.cancel(true);
                answers[i] = GeoSource.GeoAnswer.unavailable(sources.get(i).id(),
                        GeoSource.Kind.CANCELLED, "detection interrupted");
            } catch (ExecutionException e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                answers[i] = GeoSource.GeoAnswer.unavailable(sources.get(i).id(),
                        GeoSource.Kind.ERROR, cause.getMessage() == null
                        ? cause.getClass().getSimpleName() : cause.getMessage());
            }
        }
        return answers;
    }

    private CountryVerdict summarise(String address, List<CountryVerdict.Attempt> attempts,
                                     boolean truncated) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Set<String> answeredSources = new LinkedHashSet<>();
        int answered = 0;
        for (CountryVerdict.Attempt attempt : attempts) {
            if (!attempt.ok || attempt.countryCode == null) continue;
            answered++;
            answeredSources.add(attempt.source);
            Integer current = counts.get(attempt.countryCode);
            counts.put(attempt.countryCode, current == null ? 1 : current + 1);
        }

        if (answered == 0) {
            return new CountryVerdict(address, null, null,
                    CountryVerdict.Consistency.UNAVAILABLE,
                    CountryVerdict.Confidence.UNKNOWN,
                    new ArrayList<String>(), new ArrayList<String>(), attempts, repeats,
                    System.currentTimeMillis(), truncated);
        }

        String best = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > bestCount) {
                best = entry.getKey();
                bestCount = entry.getValue();
            }
        }
        List<String> conflictingSources = new ArrayList<>();
        for (CountryVerdict.Attempt attempt : attempts) {
            if (attempt.ok && attempt.countryCode != null && !attempt.countryCode.equals(best)) {
                if (!conflictingSources.contains(attempt.source)) conflictingSources.add(attempt.source);
            }
        }

        CountryVerdict.Consistency consistency;
        CountryVerdict.Confidence confidence;
        if (counts.size() == 1) {
            consistency = answered >= 2
                    ? CountryVerdict.Consistency.UNANIMOUS
                    : CountryVerdict.Consistency.UNAVAILABLE;
            if (answered >= 3 && answeredSources.size() >= 2) {
                confidence = CountryVerdict.Confidence.HIGH;
            } else if (answered >= 2) {
                confidence = CountryVerdict.Confidence.MEDIUM;
            } else {
                confidence = CountryVerdict.Confidence.LOW;
            }
        } else {
            double ratio = (double) bestCount / (double) answered;
            if (ratio >= 0.75) {
                consistency = CountryVerdict.Consistency.MAJORITY;
                confidence = CountryVerdict.Confidence.MEDIUM;
            } else {
                consistency = CountryVerdict.Consistency.DISAGREEMENT;
                confidence = CountryVerdict.Confidence.LOW;
            }
        }
        return new CountryVerdict(address, best, CountryCatalog.countryName(best), consistency,
                confidence, new ArrayList<>(answeredSources), conflictingSources, attempts,
                repeats, System.currentTimeMillis(), truncated);
    }
}
