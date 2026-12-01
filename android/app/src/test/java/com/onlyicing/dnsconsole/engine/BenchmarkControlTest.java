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
import java.util.concurrent.atomic.AtomicReference;

/**
 * Pause/resume and stop behaviour of the benchmark scheduler, with a real count of the
 * probes it issues. No network is involved; the loopback suite covers real sockets.
 */
public class BenchmarkControlTest {

    private static final TargetService TARGET = new TargetService("t", "Test", "web",
            Arrays.asList("one.example"), 443);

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

    private static BenchmarkConfig config(int samples, int workers) {
        return new BenchmarkConfig(false, samples, 800, workers, false, false, 0, "AUTO", null);
    }

    private static List<Resolver> resolvers(int count) {
        List<Resolver> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(new Resolver("R" + i, "192.0.2." + (10 + i), "test", false));
        }
        return out;
    }

    private static final class Sink implements BenchmarkEngine.Listener {
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicReference<RunSummary> summary = new AtomicReference<>();
        final CountDownLatch progressSeen = new CountDownLatch(1);

        @Override
        public void onLog(String level, String message) {
        }

        @Override
        public void onProgress(int completed, int total) {
            if (completed > 0) progressSeen.countDown();
        }

        @Override
        public void onUnit(UnitResult unit) {
        }

        @Override
        public void onFinished(RunSummary value) {
            summary.set(value);
            finished.countDown();
        }
    }

    @Test
    public void pauseStopsNewSamplesAndResumeCompletesTheRun() throws Exception {
        FakeProber prober = new FakeProber();
        prober.delayMs = 20;
        BenchmarkEngine engine = new BenchmarkEngine(prober, EDGE, NO_TCP);
        Sink sink = new Sink();
        engine.start(config(8, 2), resolvers(3), Arrays.asList(TARGET), sink);
        assertTrue(sink.progressSeen.await(10, TimeUnit.SECONDS));
        engine.pause();
        Thread.sleep(120);
        int atPause = prober.totalCalls();
        Thread.sleep(300);
        int afterPause = prober.totalCalls();
        assertTrue("pause must not keep probing (grew " + (afterPause - atPause) + ")",
                afterPause - atPause <= 3);
        assertTrue(engine.isPaused());
        engine.resume();
        assertTrue("run did not finish", sink.finished.await(30, TimeUnit.SECONDS));
        RunSummary summary = sink.summary.get();
        assertNotNull(summary);
        assertFalse(summary.cancelled);
        assertEquals(3, summary.units.size());
        for (UnitResult unit : summary.units) {
            assertEquals("the full sample count is still collected", 8, unit.samples.size());
        }
        assertTrue(prober.totalCalls() > afterPause);
    }

    @Test
    public void stopReturnsQuicklyAndKeepsCompletedUnits() throws Exception {
        FakeProber prober = new FakeProber();
        prober.delayMs = 35;
        BenchmarkEngine engine = new BenchmarkEngine(prober, EDGE, NO_TCP);
        Sink sink = new Sink();
        engine.start(config(10, 2), resolvers(4), Arrays.asList(TARGET), sink);
        assertTrue(sink.progressSeen.await(10, TimeUnit.SECONDS));
        long start = System.currentTimeMillis();
        engine.cancel();
        assertTrue("stop did not finish", sink.finished.await(5, TimeUnit.SECONDS));
        long elapsed = System.currentTimeMillis() - start;
        assertTrue("stop took " + elapsed + " ms", elapsed < 3000);
        RunSummary summary = sink.summary.get();
        assertNotNull(summary);
        assertTrue(summary.cancelled);
        assertTrue("completed units must be preserved", summary.units.size() >= 1);
        for (UnitResult unit : summary.units) {
            assertTrue(unit.samples.size() <= 10);
        }
        int calls = prober.totalCalls();
        Thread.sleep(200);
        assertEquals("nothing may be scheduled after stop", calls, prober.totalCalls());
    }

    @Test
    public void stoppingInFlightProbesClosesSocketsInsteadOfWaitingForTimeouts() throws Exception {
        try (LatencyDnsServer server = new LatencyDnsServer(2000)) {
            DnsProber prober = new DnsProber(server.port());
            final BenchmarkEngine engine = new BenchmarkEngine(prober, EDGE, NO_TCP);
            final List<Resolver> loopback = Arrays.asList(
                    new Resolver("A", "127.0.0.1", "loopback", false));
            Sink sink = new Sink();
            BenchmarkConfig slow = new BenchmarkConfig(false, 5, 5000, 1, false, false, 0,
                    "AUTO", null);
            engine.start(slow, loopback, Arrays.asList(TARGET), sink);
            Thread.sleep(300);
            long start = System.currentTimeMillis();
            engine.cancel();
            assertTrue(sink.finished.await(4, TimeUnit.SECONDS));
            long elapsed = System.currentTimeMillis() - start;
            assertTrue("closing the socket should beat the 5 s timeout, took " + elapsed + " ms",
                    elapsed < 2500);
            prober.closeAll();
        }
    }

    @Test
    public void anAbortedProberRefusesNewProbesImmediately() {
        DnsProber prober = new DnsProber(53);
        prober.abort();
        ProbeOutcome outcome = prober.probe(new Resolver("A", "192.0.2.1", "test", false),
                "host.example", true, config(3, 1));
        assertFalse(outcome.ok);
        assertEquals(ProbeOutcome.Kind.CONNECTION, outcome.kind);
        assertTrue(outcome.error.contains("stopped"));
        prober.reset();
    }

    @Test
    public void closingSocketsFromAnotherThreadEndsAnInFlightProbe() throws Exception {
        try (LatencyDnsServer server = new LatencyDnsServer("127.0.0.1", 0, 3000)) {
            final DnsProber prober = new DnsProber(server.port());
            final AtomicReference<ProbeOutcome> result = new AtomicReference<>();
            final CountDownLatch done = new CountDownLatch(1);
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    result.set(prober.probe(new Resolver("A", "127.0.0.1", "loopback", false),
                            "host.example", true,
                            new BenchmarkConfig(false, 3, 5000, 1, false, false, 0, "AUTO", null)));
                    done.countDown();
                }
            });
            worker.start();
            Thread.sleep(250);
            long start = System.currentTimeMillis();
            prober.closeAll();
            assertTrue("worker did not stop after closeAll", done.await(2, TimeUnit.SECONDS));
            long elapsed = System.currentTimeMillis() - start;
            assertTrue("closeAll must interrupt a probe on another thread, took " + elapsed + " ms",
                    elapsed < 1500);
            assertNotNull(result.get());
            assertFalse(result.get().ok);
        }
    }
}
