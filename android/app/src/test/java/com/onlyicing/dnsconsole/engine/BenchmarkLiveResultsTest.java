package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Live result delivery.
 *
 * <p>Regression under test: the engine used to submit one TCP handshake per resolver into
 * the same bounded pool <em>before</em> any measurement task, so with a large resolver set
 * the pool spent the whole handshake phase handshaking. No unit ever completed, the
 * progress counter stayed at 0/N and the results table stayed empty while the handshake
 * log kept growing. These tests pin the corrected behaviour: a finished unit reaches the
 * listener immediately, handshakes never front-run every measurement, and concurrent
 * workers neither lose nor duplicate results.</p>
 */
public class BenchmarkLiveResultsTest {

    private static final TargetService ONE_HOST = new TargetService("psn",
            "PlayStation Network", "game", Arrays.asList("web.np.playstation.com"), 443);

    private static final TargetService TWO_HOSTS = new TargetService("psn",
            "PlayStation Network", "game",
            Arrays.asList("web.np.playstation.com", "store.playstation.com"), 443);

    private static final BenchmarkEngine.EdgeProber EDGE = new BenchmarkEngine.EdgeProber() {
        @Override
        public EdgeResult probe(TargetService target, BenchmarkConfig config) {
            return EdgeResult.failed(target, target.primaryHost(), "not measured");
        }
    };

    private static final TcpHandshake NO_TCP = new TcpHandshake() {
        @Override
        public double medianMillis(String address, int port, int timeoutMs) {
            return 0;
        }
    };

    private static List<Resolver> resolvers(int count) {
        List<Resolver> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(new Resolver("R" + i, "192.0.2." + (10 + i), "test", false));
        }
        return out;
    }

    private static BenchmarkConfig config(int samples, int workers, boolean measureTcp) {
        return new BenchmarkConfig(false, samples, 500, workers, false, measureTcp, 0, "AUTO",
                null);
    }

    private static Set<String> keys(List<UnitResult> units) {
        Set<String> out = new HashSet<>();
        for (UnitResult unit : units) out.add(unit.resolver.key() + "|" + unit.host);
        return out;
    }

    /** Listener that records exactly what the UI layer would have received. */
    private static final class Sink implements BenchmarkEngine.Listener {
        final List<UnitResult> units = Collections.synchronizedList(new ArrayList<UnitResult>());
        final CountDownLatch firstUnit = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicReference<RunSummary> summary = new AtomicReference<>();
        final AtomicInteger progressAtFirstUnit = new AtomicInteger(-1);
        final AtomicInteger handshakesAtFirstUnit = new AtomicInteger(-1);
        private final CountingHandshake handshake;

        Sink(CountingHandshake handshake) {
            this.handshake = handshake;
        }

        @Override
        public void onLog(String level, String message) {
        }

        @Override
        public void onProgress(int completed, int total) {
            if (completed > 0) progressAtFirstUnit.compareAndSet(-1, completed);
        }

        @Override
        public void onUnit(UnitResult unit) {
            units.add(unit);
            if (handshake != null) handshakesAtFirstUnit.compareAndSet(-1, handshake.calls.get());
            firstUnit.countDown();
        }

        @Override
        public void onFinished(RunSummary value) {
            summary.set(value);
            finished.countDown();
        }
    }

    private static final class CountingHandshake implements TcpHandshake {
        final AtomicInteger calls = new AtomicInteger();
        private final long sleepMs;

        CountingHandshake(long sleepMs) {
            this.sleepMs = sleepMs;
        }

        @Override
        public double medianMillis(String address, int port, int timeoutMs) {
            calls.incrementAndGet();
            if (sleepMs > 0) {
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return 12.0;
        }
    }

    @Test
    public void aHandshakeBacklogNeverHoldsBackTheFirstResult() throws Exception {
        List<Resolver> resolvers = resolvers(30);
        CountingHandshake handshake = new CountingHandshake(150);
        Sink sink = new Sink(handshake);
        BenchmarkEngine engine = new BenchmarkEngine(new FakeProber(), EDGE, handshake);
        engine.start(config(3, 2, true), resolvers, Arrays.asList(ONE_HOST), sink);

        assertTrue("no measurement was delivered while the run was active",
                sink.firstUnit.await(8, TimeUnit.SECONDS));
        int atFirstUnit = sink.handshakesAtFirstUnit.get();
        assertTrue("the pool ran the whole handshake stage before the first measurement ("
                        + atFirstUnit + " of " + resolvers.size() + " handshakes)",
                atFirstUnit > 0 && atFirstUnit <= resolvers.size() / 2);
        assertTrue("progress must have moved past 0 when the first row arrives",
                sink.progressAtFirstUnit.get() > 0);

        assertTrue("the run did not finish", sink.finished.await(60, TimeUnit.SECONDS));
        RunSummary result = sink.summary.get();
        assertEquals(30, result.units.size());
        assertEquals("every handshake still runs", 30, handshake.calls.get());
        assertEquals("the handshake measurement is still recorded for every resolver",
                30, result.tcpMedian.size());
        assertEquals("every completed unit reaches the listener", 30, sink.units.size());
    }

    @Test
    public void concurrentWorkersDeliverEveryMeasurementExactlyOnce() throws Exception {
        List<Resolver> resolvers = resolvers(25);
        Sink sink = new Sink(null);
        BenchmarkEngine engine = new BenchmarkEngine(new FakeProber(), EDGE, NO_TCP);
        engine.start(config(3, 8, false), resolvers, Arrays.asList(TWO_HOSTS), sink);

        assertTrue("the run did not finish", sink.finished.await(60, TimeUnit.SECONDS));
        assertEquals("one delivery per resolver and host", 50, sink.units.size());
        assertEquals("no delivery may be duplicated", 50, keys(sink.units).size());
        assertEquals("the summary keeps exactly the delivered units",
                50, sink.summary.get().units.size());
        assertEquals(keys(sink.units), keys(sink.summary.get().units));
        for (UnitResult unit : sink.units) {
            assertEquals("a delivered unit carries its complete sample count", 3,
                    unit.samples.size());
        }
    }

    @Test
    public void aStoppedRunKeepsExactlyTheUnitsItDelivered() throws Exception {
        FakeProber prober = new FakeProber();
        prober.delayMs = 25;
        Sink sink = new Sink(null);
        BenchmarkEngine engine = new BenchmarkEngine(prober, EDGE, NO_TCP);
        engine.start(config(10, 2, false), resolvers(20), Arrays.asList(ONE_HOST), sink);

        long deadline = System.currentTimeMillis() + 15000;
        while (sink.units.size() < 2 && System.currentTimeMillis() < deadline) Thread.sleep(10);
        assertTrue("results must stream while the run is active", sink.units.size() >= 2);

        engine.cancel();
        assertTrue("stop did not finish", sink.finished.await(5, TimeUnit.SECONDS));
        RunSummary result = sink.summary.get();
        assertTrue(result.cancelled);
        assertEquals("a stop must neither drop nor duplicate delivered units",
                sink.units.size(), result.units.size());
        assertEquals(keys(sink.units), keys(result.units));
    }

    @Test
    public void rowsAppearOneResolverAtATimeAndStayRanked() {
        List<UnitResult> delivered = new ArrayList<>();
        delivered.add(unit("Slow", "192.0.2.2", 40.0, 4, 0));
        List<ResultRow> rows = RunSummary.rowsFor(delivered, ONE_HOST.key);
        assertEquals("the first finished measurement is already a row", 1, rows.size());
        assertEquals("Slow", rows.get(0).resolver.name);

        delivered.add(unit("Fast", "192.0.2.1", 12.0, 4, 0));
        rows = RunSummary.rowsFor(delivered, ONE_HOST.key);
        assertEquals(2, rows.size());
        assertEquals("partial rows are ranked, not appended in arrival order",
                "Fast", rows.get(0).resolver.name);
        assertEquals(1, rows.get(0).rank);
        assertEquals(2, rows.get(1).rank);

        delivered.add(unit("Dead", "192.0.2.3", 0, 0, 4));
        rows = RunSummary.rowsFor(delivered, ONE_HOST.key);
        assertEquals(3, rows.size());
        ResultRow dead = rows.get(2);
        assertEquals("Dead", dead.resolver.name);
        assertTrue("a failed probe contributes no latency samples", dead.samples.isEmpty());
        assertEquals(4, dead.failures);
        assertFalse(dead.eligible);
        assertEquals(0, dead.rank);
    }

    @Test
    public void failedProbesAreDeliveredButNeverBecomeSuccessfulRows() throws Exception {
        List<Resolver> resolvers = resolvers(4);
        FakeProber prober = new FakeProber();
        for (Resolver resolver : resolvers) prober.alwaysTimeout.add(resolver.address);
        Sink sink = new Sink(null);
        BenchmarkEngine engine = new BenchmarkEngine(prober, EDGE, NO_TCP);
        engine.start(config(3, 2, false), resolvers, Arrays.asList(ONE_HOST), sink);

        assertTrue("the run did not finish", sink.finished.await(30, TimeUnit.SECONDS));
        assertEquals("a failed probe is still a completed unit", 4, sink.units.size());
        for (UnitResult unit : sink.units) {
            assertTrue(unit.samples.isEmpty());
            assertEquals(3, unit.timeouts);
        }
        List<ResultRow> rows = RunSummary.rowsFor(sink.units, ONE_HOST.key);
        assertEquals(4, rows.size());
        for (ResultRow row : rows) {
            assertFalse("a failed probe must never be ranked as a measurement", row.eligible);
            assertEquals(0, row.rank);
            assertEquals(0.0, row.successRate, 1e-9);
        }
        assertNull(Ranking.best(rows));
    }

    private static UnitResult unit(String name, String address, double ms, int samples,
                                   int failures) {
        List<Double> values = new ArrayList<>();
        for (int i = 0; i < samples; i++) values.add(ms + i * 0.1);
        return new UnitResult(new Resolver(name, address, "test", false), ONE_HOST,
                ONE_HOST.primaryHost(), values, failures,
                Collections.<String>emptyList(), samples > 0, "203.0.113.9",
                samples > 0 ? null : "timeout");
    }
}
