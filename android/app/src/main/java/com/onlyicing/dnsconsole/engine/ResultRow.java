package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One table row: a resolver's pooled measurements for one target (all of the target's hostnames). */
public final class ResultRow {

    public final Resolver resolver;
    public final TargetService target;
    public final List<Double> samples;
    public final int failures;
    public final int hostCount;
    public final int verifiedHosts;
    public final String verifiedAddress;
    public final List<String> hosts;

    public final double median;
    public final double mean;
    public final double p95;
    public final double min;
    public final double max;
    public final double stddev;
    public final double jitter;
    public final int spikes;
    public final double successRate;
    /** Coefficient of variation (stddev / mean): relative stability, unit-free. */
    public final double cv;

    /** 1-based rank among eligible resolvers for this target; 0 when not ranked. */
    public int rank;
    public boolean eligible;
    /** Composite score of the active ranking profile (0 = best observed, 1 = worst). */
    public double score;
    /** Rank inside the resolver's country group when the Country profile is active. */
    public int countryRank;
    /** Profile label used for {@link #score}. */
    public String scoringProfile = "";
    /** Conditions the ranking was computed under (transport, path, target). */
    public String conditions = "";
    /** True when a TCP component was requested, TCP data existed, but this row had none. */
    public boolean tcpFallback;
    /** Median TCP handshake to the resolver in ms; 0 when it was not measured. */
    public double tcpMs;

    public ResultRow(Resolver resolver, TargetService target, List<Double> samples, int failures,
                     int hostCount, int verifiedHosts, String verifiedAddress, List<String> hosts) {
        this.resolver = resolver;
        this.target = target;
        this.samples = Collections.unmodifiableList(new ArrayList<>(samples));
        this.failures = failures;
        this.hostCount = hostCount;
        this.verifiedHosts = verifiedHosts;
        this.verifiedAddress = verifiedAddress;
        this.hosts = Collections.unmodifiableList(new ArrayList<>(hosts));
        this.median = Stats.median(this.samples);
        this.mean = Stats.mean(this.samples);
        this.p95 = Stats.p95(this.samples);
        this.min = Stats.min(this.samples);
        this.max = Stats.max(this.samples);
        this.stddev = Stats.stddev(this.samples);
        this.jitter = Stats.jitter(this.samples);
        this.spikes = Stats.spikes(this.samples);
        this.successRate = Stats.successRate(this.samples.size(), this.samples.size() + failures);
        this.cv = this.mean > 0 ? this.stddev / this.mean : 0;
    }

    public int attempts() {
        return samples.size() + failures;
    }

    /** Pools every host unit of the same resolver and target into a single row. */
    public static ResultRow aggregate(List<UnitResult> units) {
        if (units == null || units.isEmpty()) {
            throw new IllegalArgumentException("no units to aggregate");
        }
        UnitResult first = units.get(0);
        List<Double> samples = new ArrayList<>();
        List<String> hosts = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int failures = 0;
        int verifiedHosts = 0;
        String verifiedAddress = null;
        for (UnitResult unit : units) {
            samples.addAll(unit.samples);
            hosts.add(unit.host);
            failures += unit.failures;
            if (unit.verified) {
                verifiedHosts++;
                if (verifiedAddress == null) verifiedAddress = unit.verifiedAddress;
            } else if (unit.verifyError != null) {
                errors.add(unit.verifyError);
            }
        }
        return new ResultRow(first.resolver, first.target, samples, failures, units.size(),
                verifiedHosts, verifiedAddress, hosts);
    }
}
