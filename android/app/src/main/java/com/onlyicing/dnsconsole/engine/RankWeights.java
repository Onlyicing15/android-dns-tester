package com.onlyicing.dnsconsole.engine;

import java.util.Locale;

/**
 * Weights for the composite ranking score. Every weight multiplies a metric that was
 * actually measured on the rows being compared; weights only decide how much each
 * measured dimension matters. No weight can create a metric that was not measured.
 */
public final class RankWeights {

    public final double median;
    public final double mean;
    public final double p95;
    public final double jitter;
    /** Coefficient of variation (stddev/mean): relative stability, unit-free. */
    public final double cv;
    public final double failure;
    public final double tcp;
    /** Penalty for low confidence (few samples, low reply rate, unverified hosts). */
    public final double confidence;

    private RankWeights(double median, double mean, double p95, double jitter, double cv,
                        double failure, double tcp, double confidence) {
        this.median = median;
        this.mean = mean;
        this.p95 = p95;
        this.jitter = jitter;
        this.cv = cv;
        this.failure = failure;
        this.tcp = tcp;
        this.confidence = confidence;
    }

    public static RankWeights of(double median, double mean, double p95, double jitter,
                                 double cv, double failure, double tcp, double confidence) {
        return new RankWeights(Math.max(0, median), Math.max(0, mean), Math.max(0, p95),
                Math.max(0, jitter), Math.max(0, cv), Math.max(0, failure), Math.max(0, tcp),
                Math.max(0, confidence));
    }

    public double total() {
        return median + mean + p95 + jitter + cv + failure + tcp + confidence;
    }

    public boolean hasTcp() {
        return tcp > 0;
    }

    public String describe() {
        StringBuilder sb = new StringBuilder();
        append(sb, "median", median);
        append(sb, "mean", mean);
        append(sb, "p95", p95);
        append(sb, "jitter", jitter);
        append(sb, "stability", cv);
        append(sb, "failures", failure);
        append(sb, "tcp", tcp);
        append(sb, "confidence", confidence);
        return sb.length() == 0 ? "no weights set" : sb.toString();
    }

    private static void append(StringBuilder sb, String label, double value) {
        if (value <= 0) return;
        if (sb.length() > 0) sb.append(" · ");
        sb.append(String.format(Locale.US, "%s %.2f", label, value));
    }
}
