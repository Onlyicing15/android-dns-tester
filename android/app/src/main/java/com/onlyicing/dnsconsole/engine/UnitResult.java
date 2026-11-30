package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** All samples collected for one resolver against one hostname of one target. */
public final class UnitResult {

    public final Resolver resolver;
    public final TargetService target;
    public final String host;
    public final List<Double> samples;
    public final int failures;
    public final List<String> errors;
    /** True only if the real hostname returned an address from this resolver. */
    public final boolean verified;
    public final String verifiedAddress;
    public final String verifyError;

    public final double median;
    public final double mean;
    public final double p95;
    public final double min;
    public final double max;
    public final double stddev;
    public final double jitter;
    public final int spikes;
    public final double successRate;

    public UnitResult(Resolver resolver, TargetService target, String host, List<Double> samples,
                      int failures, List<String> errors, boolean verified, String verifiedAddress,
                      String verifyError) {
        this.resolver = resolver;
        this.target = target;
        this.host = host;
        this.samples = Collections.unmodifiableList(new ArrayList<>(samples));
        this.failures = failures;
        this.errors = Collections.unmodifiableList(new ArrayList<>(errors));
        this.verified = verified;
        this.verifiedAddress = verifiedAddress;
        this.verifyError = verifyError;
        this.median = Stats.median(this.samples);
        this.mean = Stats.mean(this.samples);
        this.p95 = Stats.p95(this.samples);
        this.min = Stats.min(this.samples);
        this.max = Stats.max(this.samples);
        this.stddev = Stats.stddev(this.samples);
        this.jitter = Stats.jitter(this.samples);
        this.spikes = Stats.spikes(this.samples);
        this.successRate = Stats.successRate(this.samples.size(), this.samples.size() + failures);
    }

    public int attempts() {
        return samples.size() + failures;
    }
}
