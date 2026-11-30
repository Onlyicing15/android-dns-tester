package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public class BenchmarkEngineTest {

    private final TargetService target =
            new TargetService("t", "Test", "web", Arrays.asList("host.example"), 443);

    private final List<Resolver> resolvers = Arrays.asList(
            new Resolver("A", "192.0.2.1", "test", false),
            new Resolver("B", "192.0.2.2", "test", false));

    @Test
    public void runsEveryUnitAndAggregatesTheSamples() throws Exception {
        final AtomicInteger verifications = new AtomicInteger();
        final AtomicInteger timedProbes = new AtomicInteger();

        BenchmarkEngine.Prober prober = new BenchmarkEngine.Prober() {
            @Override
            public ProbeOutcome probe(Resolver resolver, String host, boolean cacheBust,
                                      BenchmarkConfig config) {
                if (!cacheBust) {
                    verifications.incrementAndGet();
                    return ProbeOutcome.ok(5.0, "203.0.113.9", DnsMessage.RCODE_NOERROR);
                }
                double base = "192.0.2.1".equals(resolver.address) ? 10.0 : 20.0;
                int wobble = timedProbes.incrementAndGet() % 3;
                return ProbeOutcome.ok(base + wobble, "203.0.113.9", DnsMessage.RCODE_NOERROR);
            }
        };
        BenchmarkEngine.EdgeProber edgeProber = new BenchmarkEngine.EdgeProber() {
            @Override
            public EdgeResult probe(TargetService target, BenchmarkConfig config) {
                return new EdgeResult(target.key, target.name, target.primaryHost(),
                        "203.0.113.9", target.port, Arrays.asList(6.0, 7.0, 8.0), 0, null);
            }
        };

        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicReference<RunSummary> result = new AtomicReference<>();
        final AtomicInteger lastCompleted = new AtomicInteger(-1);
        final AtomicInteger lastTotal = new AtomicInteger(-1);

        BenchmarkEngine engine = new BenchmarkEngine(prober, edgeProber);
        engine.start(new BenchmarkConfig(false, 4, 1000, 2, true), resolvers,
                Arrays.asList(target), new BenchmarkEngine.Listener() {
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
                });

        assertTrue("engine did not finish", finished.await(10, TimeUnit.SECONDS));
        RunSummary summary = result.get();
        assertNotNull(summary);
        assertEquals(2, summary.units.size());
        assertEquals(2, verifications.get());
        assertEquals(8, timedProbes.get());
        assertEquals(1, summary.edges.size());
        assertTrue(summary.edgeFor("t").hasMeasurement());
        assertEquals(2, lastCompleted.get());
        assertEquals(2, lastTotal.get());
        assertFalse(summary.cancelled);

        List<ResultRow> rows = summary.rowsFor("t");
        assertEquals(2, rows.size());
        assertEquals(4, rows.get(0).samples.size());
        assertEquals(4, rows.get(0).attempts());
        assertEquals(1, rows.get(0).rank);
        assertEquals(2, rows.get(1).rank);
        assertEquals("A", Ranking.best(rows).resolver.name);
    }

    @Test
    public void failedProbesProduceAnIneligibleRowInsteadOfAVanityNumber() throws Exception {
        BenchmarkEngine.Prober prober = new BenchmarkEngine.Prober() {
            @Override
            public ProbeOutcome probe(Resolver resolver, String host, boolean cacheBust,
                                      BenchmarkConfig config) {
                return ProbeOutcome.fail("timeout");
            }
        };
        BenchmarkEngine.EdgeProber edgeProber = new BenchmarkEngine.EdgeProber() {
            @Override
            public EdgeResult probe(TargetService target, BenchmarkConfig config) {
                return EdgeResult.failed(target, target.primaryHost(), "unreachable");
            }
        };

        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicReference<RunSummary> result = new AtomicReference<>();
        BenchmarkEngine engine = new BenchmarkEngine(prober, edgeProber);
        engine.start(new BenchmarkConfig(false, 3, 500, 1, true),
                Arrays.asList(resolvers.get(0)), Arrays.asList(target),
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

        assertTrue(finished.await(10, TimeUnit.SECONDS));
        List<ResultRow> rows = result.get().rowsFor("t");
        assertEquals(1, rows.size());
        ResultRow row = rows.get(0);
        assertTrue(row.samples.isEmpty());
        assertEquals(3, row.failures);
        assertEquals(0.0, row.successRate, 0.0001);
        assertFalse(row.eligible);
        assertEquals(0, row.rank);
        assertNull(Ranking.best(rows));
    }
}
