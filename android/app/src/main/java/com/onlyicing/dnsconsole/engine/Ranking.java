package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Ranking rules.
 *
 * <p>Eligibility is unchanged: a resolver is ranked only if it verified an address for
 * every hostname of the target, produced at least three successful samples and answered
 * at least 90% of its attempts. Those are facts about the run, not preferences.</p>
 *
 * <p>Ordering is a transparent weighted score over measured metrics, normalised across
 * the rows being compared (0 = best observed, 1 = worst observed). Only the weights
 * differ between profiles. A missing metric is never invented: when TCP latency was not
 * measured, the TCP component falls back to the DNS median and the explanation says so.
 * Ties are broken deterministically: score, median, jitter, failure rate, more samples,
 * then name.</p>
 */
public final class Ranking {

    public static final double MIN_SUCCESS_RATE = 0.90;
    public static final int MIN_SAMPLES = 3;
    /** Sample count at which the sample-count part of confidence is considered complete. */
    public static final int CONFIDENT_SAMPLES = 8;

    private static final String TIE_BREAK =
            "score → median → jitter → failure rate → more samples → name";

    private Ranking() {}

    public static boolean isEligible(ResultRow row) {
        return row.hostCount > 0
                && row.verifiedHosts == row.hostCount
                && row.samples.size() >= MIN_SAMPLES
                && row.successRate >= MIN_SUCCESS_RATE;
    }

    /** Why a row cannot be ranked, or null when it is eligible. */
    public static String ineligibility(ResultRow row) {
        if (row.hostCount > 0 && row.verifiedHosts < row.hostCount) {
            return "did not return an address for every target host ("
                    + row.verifiedHosts + "/" + row.hostCount + ")";
        }
        if (row.samples.size() < MIN_SAMPLES) {
            return "fewer than " + MIN_SAMPLES + " successful samples ("
                    + row.samples.size() + ")";
        }
        if (row.successRate < MIN_SUCCESS_RATE) {
            return "reply rate below " + Math.round(MIN_SUCCESS_RATE * 100) + "% ("
                    + Math.round(row.successRate * 100) + "%)";
        }
        return null;
    }

    /** Legacy entry point: the Fastest profile, which is the historical ordering. */
    public static List<ResultRow> rank(List<ResultRow> rows) {
        return rank(rows, RankProfile.FASTEST, RankProfile.defaultWeights(RankProfile.FASTEST), null);
    }

    public static List<ResultRow> rank(List<ResultRow> rows, RankProfile profile) {
        return rank(rows, profile, RankProfile.defaultWeights(profile), null);
    }

    public static List<ResultRow> rank(List<ResultRow> rows, RankProfile profile,
                                       RankWeights weights) {
        return rank(rows, profile, weights, null);
    }

    /**
     * Marks eligibility, computes scores, assigns ranks and returns display order.
     *
     * @param conditions free-form description of the shared test conditions (transport,
     *                   network path, target), stored with the ranks for the explanation.
     */
    public static List<ResultRow> rank(List<ResultRow> rows, RankProfile profile,
                                       RankWeights weights, String conditions) {
        RankProfile effective = profile == null ? RankProfile.FASTEST : profile;
        RankWeights w = weights == null ? RankProfile.defaultWeights(effective) : weights;
        List<ResultRow> eligible = new ArrayList<>();
        List<ResultRow> rest = new ArrayList<>();
        for (ResultRow row : rows) {
            row.eligible = isEligible(row);
            row.rank = 0;
            row.countryRank = 0;
            row.score = 0;
            row.scoringProfile = effective.label;
            row.conditions = conditions == null ? "" : conditions;
            if (row.eligible) eligible.add(row);
            else rest.add(row);
        }
        if (eligible.isEmpty()) {
            sortByName(rest);
            return rest;
        }

        final Bounds bounds = Bounds.of(eligible);
        final boolean tcpAvailable = bounds.maxTcp > 0;
        for (ResultRow row : eligible) {
            row.score = score(row, w, bounds, tcpAvailable);
            row.tcpFallback = w.hasTcp() && tcpAvailable && row.tcpMs <= 0;
        }

        if (effective == RankProfile.COUNTRY) {
            final Map<String, Double> groupBest = groupBest(eligible);
            Collections.sort(eligible, new Comparator<ResultRow>() {
                @Override
                public int compare(ResultRow a, ResultRow b) {
                    // Rows without a supported country never rank above a real country.
                    boolean unknownA = "unknown".equals(groupOf(a));
                    boolean unknownB = "unknown".equals(groupOf(b));
                    if (unknownA != unknownB) return unknownA ? 1 : -1;
                    int c = Double.compare(groupBest.get(groupOf(a)), groupBest.get(groupOf(b)));
                    if (c != 0) return c;
                    c = groupOf(a).compareToIgnoreCase(groupOf(b));
                    if (c != 0) return c;
                    return compareRows(a, b);
                }
            });
            Map<String, Integer> seen = new LinkedHashMap<>();
            for (ResultRow row : eligible) {
                String group = groupOf(row);
                Integer count = seen.get(group);
                int next = count == null ? 1 : count + 1;
                seen.put(group, next);
                row.countryRank = next;
            }
        } else {
            Collections.sort(eligible, new Comparator<ResultRow>() {
                @Override
                public int compare(ResultRow a, ResultRow b) {
                    return compareRows(a, b);
                }
            });
        }

        List<ResultRow> ordered = new ArrayList<>(eligible);
        int next = 0;
        for (ResultRow row : ordered) row.rank = ++next;
        sortByName(rest);
        ordered.addAll(rest);
        return ordered;
    }

    /** Score with every component and its weighted contribution, for the detail dialog. */
    public static String explain(ResultRow row, RankProfile profile, RankWeights weights) {
        RankProfile effective = profile == null ? RankProfile.FASTEST : profile;
        RankWeights w = weights == null ? RankProfile.defaultWeights(effective) : weights;
        StringBuilder sb = new StringBuilder();
        sb.append(effective.label.toUpperCase(Locale.ROOT)).append(" profile\n");
        if (!row.eligible) {
            sb.append("Not ranked: ").append(ineligibility(row)).append('\n');
        } else {
            sb.append(String.format(Locale.US, "Score %.3f (0 = best observed, 1 = worst in this table)\n",
                    row.score));
        }
        sb.append("Weights: ").append(w.describe()).append('\n');
        sb.append("Components (normalised across this table):\n");
        appendComponent(sb, "median", fmt(row.median), w.median);
        appendComponent(sb, "mean", fmt(row.mean), w.mean);
        appendComponent(sb, "p95", fmt(row.p95), w.p95);
        appendComponent(sb, "jitter", fmt(row.jitter), w.jitter);
        appendComponent(sb, "stability (CV)", String.format(Locale.US, "%.2f", row.cv), w.cv);
        appendComponent(sb, "failure rate", String.format(Locale.US, "%.1f%%",
                100.0 - row.successRate * 100.0), w.failure);
        if (row.tcpMs > 0) {
            appendComponent(sb, "TCP handshake", fmt(row.tcpMs), w.tcp);
        } else if (w.hasTcp()) {
            sb.append("· TCP handshake: not measured");
            if (row.tcpFallback) sb.append(" (fell back to the DNS median)");
            sb.append('\n');
        }
        appendComponent(sb, "confidence", confidencePercent(row) + "%", w.confidence);
        sb.append("Tie-break: ").append(TIE_BREAK).append('\n');
        sb.append("Country: ").append(CountryDirectory.labelOf(row.resolver));
        if (row.countryRank > 0) sb.append(" · country rank #").append(row.countryRank);
        sb.append('\n');
        if (row.conditions != null && !row.conditions.isEmpty()) {
            sb.append("Conditions: ").append(row.conditions).append('\n');
        }
        return sb.toString();
    }

    private static void appendComponent(StringBuilder sb, String label, String value, double weight) {
        sb.append("· ").append(label).append(' ').append(value);
        sb.append(weight > 0
                ? String.format(Locale.US, " · weight %.2f", weight)
                : " · weight 0 (not scored)");
        sb.append('\n');
    }

    /**
     * Confidence 0..1 from facts the run produced: how many samples were collected,
     * what share of attempts answered, and whether the target hostnames verified.
     */
    public static double confidence(ResultRow row) {
        double samples = Math.min(1.0, (double) row.samples.size() / (double) CONFIDENT_SAMPLES);
        double verification = row.hostCount <= 0 ? 0
                : (double) row.verifiedHosts / (double) row.hostCount;
        return Math.max(0, Math.min(1, 0.5 * samples + 0.3 * row.successRate + 0.2 * verification));
    }

    public static int confidencePercent(ResultRow row) {
        return (int) Math.round(confidence(row) * 100);
    }

    public static String groupOf(ResultRow row) {
        return CountryDirectory.groupOf(row.resolver);
    }

    /** Best resolver for one target, or null when nobody is eligible. */
    public static ResultRow best(List<ResultRow> rankedRows) {
        for (ResultRow row : rankedRows) {
            if (row.eligible) return row;
        }
        return null;
    }

    /** Aggregated ranking across every target that was measured (Fastest ordering). */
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

    // ------------------------------------------------------------------ internals

    private static double score(ResultRow row, RankWeights w, Bounds b, boolean tcpAvailable) {
        double tcpNorm = row.tcpMs > 0 ? norm(row.tcpMs, b.minTcp, b.maxTcp)
                : (tcpAvailable ? 1.0 : norm(row.median, b.minMedian, b.maxMedian));
        double total = w.median * norm(row.median, b.minMedian, b.maxMedian)
                + w.mean * norm(row.mean, b.minMean, b.maxMean)
                + w.p95 * norm(row.p95, b.minP95, b.maxP95)
                + w.jitter * norm(row.jitter, b.minJitter, b.maxJitter)
                + w.cv * norm(row.cv, b.minCv, b.maxCv)
                + w.failure * (1.0 - row.successRate)
                + w.tcp * tcpNorm
                + w.confidence * (1.0 - confidence(row));
        double sum = w.total();
        return sum <= 0 ? 0 : total / sum;
    }

    private static double norm(double value, double min, double max) {
        if (!(max > min)) return 0;
        return Math.max(0, Math.min(1, (value - min) / (max - min)));
    }

    private static int compareRows(ResultRow a, ResultRow b) {
        int c = Double.compare(a.score, b.score);
        if (c != 0) return c;
        c = Double.compare(a.median, b.median);
        if (c != 0) return c;
        c = Double.compare(a.jitter, b.jitter);
        if (c != 0) return c;
        c = Double.compare(b.successRate, a.successRate);
        if (c != 0) return c;
        c = Integer.compare(b.samples.size(), a.samples.size());
        if (c != 0) return c;
        return a.resolver.name.compareToIgnoreCase(b.resolver.name);
    }

    private static void sortByName(List<ResultRow> rows) {
        Collections.sort(rows, new Comparator<ResultRow>() {
            @Override
            public int compare(ResultRow a, ResultRow b) {
                return a.resolver.name.compareToIgnoreCase(b.resolver.name);
            }
        });
    }

    private static Map<String, Double> groupBest(List<ResultRow> rows) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (ResultRow row : rows) {
            String group = groupOf(row);
            Double current = out.get(group);
            if (current == null || row.score < current) out.put(group, row.score);
        }
        return out;
    }

    private static String fmt(double value) {
        return String.format(Locale.US, "%.1f ms", value);
    }

    private static final class Bounds {
        double minMedian = Double.MAX_VALUE;
        double maxMedian = -Double.MAX_VALUE;
        double minMean = Double.MAX_VALUE;
        double maxMean = -Double.MAX_VALUE;
        double minP95 = Double.MAX_VALUE;
        double maxP95 = -Double.MAX_VALUE;
        double minJitter = Double.MAX_VALUE;
        double maxJitter = -Double.MAX_VALUE;
        double minCv = Double.MAX_VALUE;
        double maxCv = -Double.MAX_VALUE;
        double minTcp = Double.MAX_VALUE;
        double maxTcp = -Double.MAX_VALUE;

        static Bounds of(List<ResultRow> rows) {
            Bounds b = new Bounds();
            for (ResultRow row : rows) {
                b.minMedian = Math.min(b.minMedian, row.median);
                b.maxMedian = Math.max(b.maxMedian, row.median);
                b.minMean = Math.min(b.minMean, row.mean);
                b.maxMean = Math.max(b.maxMean, row.mean);
                b.minP95 = Math.min(b.minP95, row.p95);
                b.maxP95 = Math.max(b.maxP95, row.p95);
                b.minJitter = Math.min(b.minJitter, row.jitter);
                b.maxJitter = Math.max(b.maxJitter, row.jitter);
                b.minCv = Math.min(b.minCv, row.cv);
                b.maxCv = Math.max(b.maxCv, row.cv);
                if (row.tcpMs > 0) {
                    b.minTcp = Math.min(b.minTcp, row.tcpMs);
                    b.maxTcp = Math.max(b.maxTcp, row.tcpMs);
                }
            }
            if (b.maxTcp <= 0) {
                b.minTcp = 0;
                b.maxTcp = 0;
            }
            return b;
        }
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
            return new Overall(resolver, Stats.median(samples), Stats.jitter(samples), success,
                    samples.size());
        }
    }
}
