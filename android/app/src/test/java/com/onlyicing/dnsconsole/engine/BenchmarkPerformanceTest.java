package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Compares the 2.1 scheduler with the 2.2 scheduler under identical conditions: the same
 * three resolvers (three loopback addresses on the same port, so per-resolver pacing is
 * exercised like it is on a phone), the same targets, sample count and timeout, and the same
 * simulated response latency. Nothing here touches the internet.
 */
public class BenchmarkPerformanceTest {

    private static final int SERVER_DELAY_MS = 15;

    private static final TargetService TARGET = new TargetService("t", "Test", "web",
            Arrays.asList("one.example", "two.example"), 443);

    private static List<Resolver> resolvers() {
        return Arrays.asList(
                new Resolver("A", "127.0.0.1", "loopback", false),
                new Resolver("B", "127.0.0.2", "loopback", false),
                new Resolver("C", "127.0.0.3", "loopback", false));
    }

    private static final BenchmarkEngine.EdgeProber EDGE = new BenchmarkEngine.EdgeProber() {
        @Override
        public EdgeResult probe(TargetService target, BenchmarkConfig config) {
            return EdgeResult.failed(target, target.primaryHost(), "not measured in this test");
        }
    };

    /** Three resolvers listening on the same port on different loopback addresses. */
    private static final class Servers implements AutoCloseable {
        final LatencyDnsServer a;
        final LatencyDnsServer b;
        final LatencyDnsServer c;

        Servers() throws Exception {
            a = new LatencyDnsServer("127.0.0.1", 0, SERVER_DELAY_MS);
            int port = a.port();
            b = new LatencyDnsServer("127.0.0.2", port, SERVER_DELAY_MS);
            c = new LatencyDnsServer("127.0.0.3", port, SERVER_DELAY_MS);
        }

        int port() {
            return a.port();
        }

        @Override
        public void close() {
            a.close();
            b.close();
            c.close();
        }
    }

    @Test
    public void parallelSchedulerIsFasterThanTheLegacyOneWithIdenticalResults() throws Exception {
        try (Servers servers = new Servers()) {
            DnsProber prober = new DnsProber(servers.port());
            // 4 workers was the shipped default in 2.1.0, so this compares the two schedulers
            // at the concurrency a user actually ran with.
            BenchmarkConfig config = new BenchmarkConfig(false, 8, 1500, 4, false);

            long legacyStart = System.nanoTime();
            RunSummary legacy = LegacyBenchmark.run(config, resolvers(), Arrays.asList(TARGET),
                    prober, EDGE);
            long legacyMs = (System.nanoTime() - legacyStart) / 1_000_000L;
            prober.closeAll();

            long optimisedStart = System.nanoTime();
            RunSummary optimised = runEngine(prober, config, resolvers(), Arrays.asList(TARGET));
            long optimisedMs = (System.nanoTime() - optimisedStart) / 1_000_000L;
            prober.closeAll();

            // Same work, same measurements.
            assertEquals(legacy.units.size(), optimised.units.size());
            assertEquals(legacy.successes(), optimised.successes());
            assertEquals(6 * config.samples, optimised.successes());
            for (UnitResult unit : optimised.units) {
                assertEquals("every unit keeps its full sample count",
                        config.samples, unit.samples.size());
                assertEquals(0, unit.failures);
                assertEquals(0, unit.timeouts);
                assertEquals(0, unit.connectionFailures);
                assertTrue("median should be near the simulated latency: " + unit.median,
                        unit.median >= SERVER_DELAY_MS * 0.8);
                assertTrue("median should not include a 60 ms sleep: " + unit.median,
                        unit.median < SERVER_DELAY_MS * 4.0);
                assertTrue(unit.p95 >= unit.median * 0.9);
                assertTrue(unit.jitter >= 0);
            }
            assertEquals(legacy.rowsFor("t").size(), optimised.rowsFor("t").size());
            for (ResultRow row : optimised.rowsFor("t")) {
                assertTrue("all rows should be ranked", row.eligible && row.rank > 0);
            }

            // Also record the new auto-tuned default concurrency, without asserting a timing
            // relationship to the 4-worker run (that would be noise-sensitive).
            long autoStart = System.nanoTime();
            RunSummary auto = runEngine(prober, new BenchmarkConfig(false, 8, 1500,
                    BenchmarkConfig.DEFAULT_WORKERS, false), resolvers(), Arrays.asList(TARGET));
            long autoMs = (System.nanoTime() - autoStart) / 1_000_000L;
            prober.closeAll();
            assertEquals(6 * config.samples, auto.successes());
            System.out.println("benchmark: auto-workers(" + BenchmarkConfig.DEFAULT_WORKERS + ")="
                    + autoMs + " ms for the same 48 samples");

            double speedup = (double) legacyMs / Math.max(1, optimisedMs);
            System.out.println("benchmark: legacy=" + legacyMs + " ms, optimised=" + optimisedMs
                    + " ms, speedup=" + String.format(java.util.Locale.US, "%.2f", speedup) + "x"
                    + " (6 units x 8 samples, " + SERVER_DELAY_MS + " ms simulated RTT,"
                    + " 3 resolvers)");
            assertTrue("expected a large speedup, got " + speedup + "x", speedup >= 1.8);
            assertTrue("optimised run should stay well under the legacy time",
                    optimisedMs < legacyMs);
        }
    }

    @Test
    public void everyConcurrencySettingProducesTheSameMeasurements() throws Exception {
        try (Servers servers = new Servers()) {
            DnsProber prober = new DnsProber(servers.port());
            List<Double> medians = new ArrayList<>();
            for (int workers : new int[]{1, 4, 8}) {
                BenchmarkConfig config = new BenchmarkConfig(false, 6, 1500, workers, false);
                RunSummary summary = runEngine(prober, config, resolvers(), Arrays.asList(TARGET));
                prober.closeAll();
                assertEquals("workers=" + workers, 6 * config.samples, summary.successes());
                for (UnitResult unit : summary.units) {
                    assertEquals("workers=" + workers, config.samples, unit.samples.size());
                }
                ResultRow first = summary.rowsFor("t").get(0);
                medians.add(first.median);
                assertTrue("workers=" + workers + " median " + first.median,
                        first.median >= SERVER_DELAY_MS * 0.8);
            }
            for (int i = 1; i < medians.size(); i++) {
                double spread = Math.abs(medians.get(i) - medians.get(0));
                assertTrue("medians should match across concurrency settings: " + medians,
                        spread < SERVER_DELAY_MS * 1.5);
            }
        }
    }

    @Test
    public void progressAndEtaAreReportedWhileRunning() throws Exception {
        try (Servers servers = new Servers()) {
            DnsProber prober = new DnsProber(servers.port());
            final List<Long> etas = new ArrayList<>();
            final AtomicInteger lastCompleted = new AtomicInteger();
            final AtomicInteger lastTotal = new AtomicInteger();
            final CountDownLatch finished = new CountDownLatch(1);
            final AtomicReference<RunSummary> result = new AtomicReference<>();
            BenchmarkConfig config = new BenchmarkConfig(false, 5, 1200, 4, false);
            new BenchmarkEngine(prober, EDGE).start(config, resolvers(), Arrays.asList(TARGET),
                    new BenchmarkEngine.Listener() {
                        @Override
                        public void onLog(String level, String message) {
                        }

                        @Override
                        public void onProgress(int completed, int total) {
                            lastCompleted.set(completed);
                            lastTotal.set(total);
                        }

                        @Override
                        public void onUnit(UnitResult unit) {
                        }

                        @Override
                        public void onFinished(RunSummary summary) {
                            result.set(summary);
                            finished.countDown();
                        }

                        @Override
                        public void onEta(long etaMs, int inFlight) {
                            synchronized (etas) {
                                etas.add(etaMs);
                            }
                            assertTrue(inFlight >= 0);
                        }
                    });
            assertTrue(finished.await(20, TimeUnit.SECONDS));
            assertEquals(6, lastCompleted.get());
            assertEquals(6, lastTotal.get());
            assertNotNull(result.get());
            assertFalse(result.get().cancelled);
            synchronized (etas) {
                assertFalse("at least one ETA should be reported", etas.isEmpty());
                for (long eta : etas) assertTrue("ETA must not be negative", eta >= 0);
            }
            prober.closeAll();
        }
    }

    private static RunSummary runEngine(DnsProber prober, BenchmarkConfig config,
                                        List<Resolver> resolvers, List<TargetService> targets)
            throws Exception {
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicReference<RunSummary> result = new AtomicReference<>();
        new BenchmarkEngine(prober, EDGE).start(config, resolvers, targets,
                new BenchmarkEngine.Listener() {
                    @Override
                    public void onLog(String level, String message) {
                    }

                    @Override
                    public void onProgress(int completed, int total) {
                    }

                    @Override
                    public void onUnit(UnitResult unit) {
                    }

                    @Override
                    public void onFinished(RunSummary summary) {
                        result.set(summary);
                        finished.countDown();
                    }
                });
        assertTrue("benchmark did not finish", finished.await(30, TimeUnit.SECONDS));
        return result.get();
    }
}
