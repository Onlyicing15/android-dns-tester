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
    /** Failed attempts split by cause, so timeouts are never shown as "connection refused". */
    public final int timeouts;
    public final int connectionFailures;
    public final int invalidReplies;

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
        this(resolver, target, host, samples, failures, errors, verified, verifiedAddress,
                verifyError, 0, 0, 0);
    }

    public UnitResult(Resolver resolver, TargetService target, String host, List<Double> samples,
                      int failures, List<String> errors, boolean verified, String verifiedAddress,
                      String verifyError, int timeouts, int connectionFailures, int invalidReplies) {
        this.resolver = resolver;
        this.target = target;
        this.host = host;
        this.samples = Collections.unmodifiableList(new ArrayList<>(samples));
        this.failures = failures;
        this.errors = Collections.unmodifiableList(new ArrayList<>(errors));
        this.verified = verified;
        this.verifiedAddress = verifiedAddress;
        this.verifyError = verifyError;
        this.timeouts = timeouts;
        this.connectionFailures = connectionFailures;
        this.invalidReplies = invalidReplies;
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

    /** Dominant failure class for this unit, or null when every attempt succeeded. */
    public String dominantFailure() {
        if (failures == 0) return null;
        if (timeouts >= connectionFailures && timeouts >= invalidReplies) return "timeout";
        if (connectionFailures >= invalidReplies) return "connection failure";
        return "invalid response";
    }
}
