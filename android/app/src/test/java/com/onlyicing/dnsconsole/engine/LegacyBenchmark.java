package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The pre-2.2.0 scheduler, kept verbatim for the performance comparison: one task per
 * (resolver, host) on a 4-worker pool, a verification query, then every sample separated by
 * a fixed {@link BenchmarkConfig#GAP_MS} sleep. It is only used by the benchmark test.
 */
final class LegacyBenchmark {

    private LegacyBenchmark() {
    }

    static RunSummary run(final BenchmarkConfig config, List<Resolver> resolvers,
                          List<TargetService> targets, final BenchmarkEngine.Prober prober,
                          final BenchmarkEngine.EdgeProber edgeProber) throws Exception {
        long startedAt = System.currentTimeMillis();
        final List<UnitResult> units = Collections.synchronizedList(new ArrayList<UnitResult>());
        final List<EdgeResult> edges = Collections.synchronizedList(new ArrayList<EdgeResult>());
        ExecutorService pool = Executors.newFixedThreadPool(config.workers);
        List<Future<?>> futures = new ArrayList<>();
        try {
            if (config.measureEdge) {
                for (final TargetService target : targets) {
                    futures.add(pool.submit(new Runnable() {
                        @Override
                        public void run() {
                            edges.add(edgeProber.probe(target, config));
                        }
                    }));
                }
            }
            for (final Resolver resolver : resolvers) {
                for (final TargetService target : targets) {
                    for (final String host : target.hosts) {
                        futures.add(pool.submit(new Runnable() {
                            @Override
                            public void run() {
                                units.add(measure(resolver, target, host, config, prober));
                            }
                        }));
                    }
                }
            }
            for (Future<?> future : futures) future.get();
        } finally {
            pool.shutdown();
        }
        return new RunSummary(units, edges, false, startedAt,
                System.currentTimeMillis() - startedAt, config, resolvers, targets);
    }

    private static UnitResult measure(Resolver resolver, TargetService target, String host,
                                      BenchmarkConfig config, BenchmarkEngine.Prober prober) {
        boolean verified = false;
        String verifiedAddress = null;
        String verifyError = null;
        ProbeOutcome check = prober.probe(resolver, host, false, config);
        if (check.ok && check.address != null) {
            verified = true;
            verifiedAddress = check.address;
        } else if (check.ok) {
            verifyError = DnsMessage.rcodeName(check.rcode) + " (no address)";
        } else {
            verifyError = check.error;
        }
        List<Double> samples = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int failures = 0;
        for (int i = 0; i < config.samples; i++) {
            ProbeOutcome outcome = prober.probe(resolver, host, true, config);
            if (outcome.ok) {
                samples.add(outcome.ms);
            } else {
                failures++;
                if (errors.size() < 3) errors.add(outcome.error);
            }
            if (i + 1 < config.samples) {
                try {
                    Thread.sleep(BenchmarkConfig.GAP_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return new UnitResult(resolver, target, host, samples, failures, errors, verified,
                verifiedAddress, verifyError);
    }
}
