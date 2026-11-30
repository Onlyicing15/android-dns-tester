package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ranking rules. There is no synthetic 0-100 score anywhere: a resolver is eligible
 * only if it answered at least 90% of the timed probes, produced enough samples, and
 * returned a real address for every hostname of the target. Eligible resolvers are
 * ordered by median resolve time, then by jitter, then by failure rate.
 */
public final class Ranking {

    public static final double MIN_SUCCESS_RATE = 0.90;
    public static final int MIN_SAMPLES = 3;

    private Ranking() {}

    public static boolean isEligible(ResultRow row) {
        return row.hostCount > 0
                && row.verifiedHosts == row.hostCount
                && row.samples.size() >= MIN_SAMPLES
                && row.successRate >= MIN_SUCCESS_RATE;
    }

    /** Marks eligibility, assigns ranks and returns the rows in display order. */
    public static List<ResultRow> rank(List<ResultRow> rows) {
        for (ResultRow row : rows) {
            row.eligible = isEligible(row);
            row.rank = 0;
        }
        List<ResultRow> sorted = new ArrayList<>(rows);
        Collections.sort(sorted, new Comparator<ResultRow>() {
            @Override
            public int compare(ResultRow a, ResultRow b) {
                if (a.eligible != b.eligible) return a.eligible ? -1 : 1;
                if (a.eligible) {
                    int c = Double.compare(a.median, b.median);
                    if (c != 0) return c;
                    c = Double.compare(a.jitter, b.jitter);
                    if (c != 0) return c;
                    c = Double.compare(b.successRate, a.successRate);
                    if (c != 0) return c;
                }
                return a.resolver.name.compareToIgnoreCase(b.resolver.name);
            }
        });
        int next = 0;
        for (ResultRow row : sorted) {
            if (row.eligible) row.rank = ++next;
        }
        return sorted;
    }

    /** Best resolver for one target, or null when nobody is eligible. */
    public static ResultRow best(List<ResultRow> rankedRows) {
        for (ResultRow row : rankedRows) {
            if (row.eligible) return row;
        }
        return null;
    }

    /** Aggregated ranking across every target that was measured. */
    public static Overall bestOverall(List<ResultRow> rows) {
        Map<String, Pool> pools = new LinkedHashMap<>();
        for (ResultRow row : rows) {
            Pool pool = pools.get(row.resolver.key());
            if (pool == null) {
                pool = new Pool(row.resolver);
                pools.put(row.resolver.key(), pool);
            }
            pool.add(row);
        }
        Overall best = null;
        for (Pool pool : pools.values()) {
            Overall overall = pool.overall();
            if (overall == null) continue;
            if (best == null || overall.median < best.median) best = overall;
        }
        return best;
    }

    /** Result of pooling one resolver across all measured targets. */
    public static final class Overall {
        public final Resolver resolver;
        public final double median;
        public final double jitter;
        public final double successRate;
        public final int samples;

        Overall(Resolver resolver, double median, double jitter, double successRate, int samples) {
            this.resolver = resolver;
            this.median = median;
            this.jitter = jitter;
            this.successRate = successRate;
            this.samples = samples;
        }
    }

    private static final class Pool {
        final Resolver resolver;
        final List<Double> samples = new ArrayList<>();
        int failures;
        int hosts;
        int verifiedHosts;

        Pool(Resolver resolver) {
            this.resolver = resolver;
        }

        void add(ResultRow row) {
            samples.addAll(row.samples);
            failures += row.failures;
            hosts += row.hostCount;
            verifiedHosts += row.verifiedHosts;
        }

        Overall overall() {
            if (hosts == 0 || verifiedHosts != hosts) return null;
            double success = Stats.successRate(samples.size(), samples.size() + failures);
            if (samples.size() < MIN_SAMPLES || success < MIN_SUCCESS_RATE) return null;
            return new Overall(resolver, Stats.median(samples), Stats.jitter(samples), success, samples.size());
        }
    }
}
