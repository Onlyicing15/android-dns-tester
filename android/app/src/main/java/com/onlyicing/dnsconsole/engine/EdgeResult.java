package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Endpoint reachability for one target: the time to open a TCP connection to the
 * service's real host on the service port. The address is resolved through the
 * device's system resolver *before* the timer starts, so this number contains no
 * DNS time and is never mixed into resolver rankings.
 */
public final class EdgeResult {

    public final String targetKey;
    public final String targetName;
    public final String host;
    public final String address;
    public final int port;
    public final List<Double> samples;
    public final int failures;
    public final double median;
    public final double jitter;
    public final double min;
    public final double max;
    public final double successRate;
    public final String error;

    public EdgeResult(String targetKey, String targetName, String host, String address,
                      int port, List<Double> samples, int failures, String error) {
        this.targetKey = targetKey;
        this.targetName = targetName;
        this.host = host;
        this.address = address;
        this.port = port;
        this.samples = Collections.unmodifiableList(new ArrayList<>(samples));
        this.failures = failures;
        this.median = Stats.median(this.samples);
        this.jitter = Stats.jitter(this.samples);
        this.min = Stats.min(this.samples);
        this.max = Stats.max(this.samples);
        this.successRate = Stats.successRate(this.samples.size(), this.samples.size() + failures);
        this.error = error;
    }

    public static EdgeResult failed(TargetService target, String host, String error) {
        return new EdgeResult(target.key, target.name, host, null, target.port,
                new ArrayList<Double>(), 0, error);
    }

    public boolean hasMeasurement() {
        return !samples.isEmpty();
    }
}
