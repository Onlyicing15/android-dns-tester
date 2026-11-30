package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Small, dependency-free statistics used by the benchmark. Every number shown in the
 * app comes from one of these functions, so the definitions in the About workspace
 * and the values in the table can never drift apart.
 */
public final class Stats {

    private Stats() {}

    public static double median(List<Double> values) {
        if (values == null || values.isEmpty()) return 0;
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int n = sorted.size();
        if (n % 2 == 1) return sorted.get(n / 2);
        return (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }

    public static double mean(List<Double> values) {
        if (values == null || values.isEmpty()) return 0;
        double sum = 0;
        for (double v : values) sum += v;
        return sum / values.size();
    }

    public static double min(List<Double> values) {
        if (values == null || values.isEmpty()) return 0;
        double m = Double.MAX_VALUE;
        for (double v : values) m = Math.min(m, v);
        return m;
    }

    public static double max(List<Double> values) {
        if (values == null || values.isEmpty()) return 0;
        double m = -Double.MAX_VALUE;
        for (double v : values) m = Math.max(m, v);
        return m;
    }

    /** Nearest-rank 95th percentile. */
    public static double p95(List<Double> values) {
        if (values == null || values.isEmpty()) return 0;
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int index = (int) Math.ceil(0.95 * sorted.size()) - 1;
        index = Math.max(0, Math.min(sorted.size() - 1, index));
        return sorted.get(index);
    }

    /** Population standard deviation (the samples are the whole measurement, not a sample of a population). */
    public static double stddev(List<Double> values) {
        if (values == null || values.isEmpty()) return 0;
        double mean = mean(values);
        double sum = 0;
        for (double v : values) {
            double d = v - mean;
            sum += d * d;
        }
        return Math.sqrt(sum / values.size());
    }

    /**
     * Mean absolute difference between consecutive successful samples, in milliseconds.
     * This is the drill-down "jitter" number: it answers "how much does the next lookup
     * differ from the one before it", not "how far is it from the average".
     */
    public static double jitter(List<Double> orderedSamples) {
        if (orderedSamples == null || orderedSamples.size() < 2) return 0;
        double sum = 0;
        int pairs = 0;
        for (int i = 1; i < orderedSamples.size(); i++) {
            sum += Math.abs(orderedSamples.get(i) - orderedSamples.get(i - 1));
            pairs++;
        }
        return pairs == 0 ? 0 : sum / pairs;
    }

    /**
     * Samples slower than both 2x the median and the median plus 25 ms. The floor stops
     * a sub-millisecond resolver from reporting every 1 ms wobble as a spike.
     */
    public static int spikes(List<Double> values) {
        if (values == null || values.isEmpty()) return 0;
        double median = median(values);
        double threshold = Math.max(median * 2.0, median + 25.0);
        int count = 0;
        for (double v : values) if (v > threshold) count++;
        return count;
    }

    public static double successRate(int successes, int total) {
        if (total <= 0) return 0;
        return (double) successes / (double) total;
    }
}
