package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Measures the discovery pipeline against the naive alternative on the same work: the
 * naive scan spends the full deep sample count on every candidate, while the discovery
 * scan screens first and only deepens candidates that answered.
 *
 * <p>This is a scheduling/volume benchmark with a deterministic in-process prober, so it
 * measures how much redundant probing the pipeline removes. Network latency and real
 * resolver behaviour are covered by the loopback tests, not by this number.</p>
 */
public class DiscoveryPerformanceTest {

    private static final int CANDIDATES = 30;
    private static final int DEEP_SAMPLES = 8;

    private static final TargetService TARGET = new TargetService("t", "Test", "web",
            Arrays.asList("one.example"), 443);

    @Test
    public void screeningFirstDoesLessWorkThanProbingEveryCandidateDeeply() throws Exception {
        FakeProber prober = new FakeProber();
        prober.delayMs = 2;
        // Half the candidates never answer; a naive scan still pays for all their samples.
        prober.deadModulo = 2;

        long baselineStart = System.nanoTime();
        for (int i = 0; i < CANDIDATES; i++) {
            Resolver resolver = new Resolver("R" + i, "198.18.0." + i, "test", false);
            BenchmarkConfig config = new BenchmarkConfig(false, DEEP_SAMPLES, 800, 1, false,
                    false, 0, "AUTO", null);
            prober.probe(resolver, TARGET.primaryHost(), false, config);
            for (int s = 0; s < DEEP_SAMPLES; s++) {
                // Identical per-resolver pacing, so the comparison is about the pipeline.
                try {
                    Thread.sleep(BenchmarkConfig.MIN_RESOLVER_INTERVAL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                prober.probe(resolver, TARGET.primaryHost(), true, config);
            }
        }
        long baselineMs = (System.nanoTime() - baselineStart) / 1_000_000L;
        int baselineCalls = prober.totalCalls();

        FakeProber scanProber = new FakeProber();
        scanProber.delayMs = 2;
        scanProber.deadModulo = prober.deadModulo;
        // A deliberately difficult pool: about half of the addresses never answer.
        DiscoverySpec spec = DiscoverySpec.builder()
                .mode(DiscoverySpec.Mode.SELECTED_ONLY)
                .countries(new LinkedHashSet<>(Arrays.asList("ZZ")))
                .ranges("198.18.0.0/24")
                .rangeCandidates(CANDIDATES)
                .maxResolvers(CANDIDATES)
                .perCountry(CANDIDATES)
                .screenSamples(1)
                .deepSamples(DEEP_SAMPLES)
                .detectCountries(false)
                .build();
        ScanSession session = new ScanSession(scanProber, new TcpHandshake() {
            @Override
            public double medianMillis(String address, int port, int timeoutMs) {
                return 0;
            }
        }, null, new CountryDirectory(), null);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<ScanSession.Outcome> outcome = new AtomicReference<>();
        long adaptiveStart = System.nanoTime();
        session.start(spec, TARGET, new BenchmarkConfig(false, DEEP_SAMPLES, 800, 4, false,
                false, 0, "AUTO", null), new ScanSession.Listener() {
            @Override
            public void onLog(String level, String message) {
            }

            @Override
            public void onProgress(ScanSession.Progress progress) {
            }

            @Override
            public void onRow(ScanSession.ScreeningRow row) {
            }

            @Override
            public void onCountry(Resolver resolver, CountryVerdict verdict) {
            }

            @Override
            public void onFinished(ScanSession.Outcome value) {
                outcome.set(value);
                done.countDown();
            }
        });
        assertTrue(done.await(60, TimeUnit.SECONDS));
        long adaptiveMs = (System.nanoTime() - adaptiveStart) / 1_000_000L;
        ScanSession.Outcome result = outcome.get();
        assertFalse(result.cancelled);
        int adaptiveCalls = scanProber.totalCalls();
        int measured = 0;
        for (ScanSession.ScreeningRow row : result.rows) {
            if (!row.samples.isEmpty()) measured++;
        }
        assertTrue("some candidates must still answer", measured > 0);
        for (ScanSession.ScreeningRow row : result.rows) {
            if (!row.samples.isEmpty()) {
                assertTrue("answered candidates are deepened: " + row.samples.size(),
                        row.samples.size() >= DEEP_SAMPLES - 1);
            }
        }
        double saved = 100.0 * (baselineCalls - adaptiveCalls) / Math.max(1, baselineCalls);
        System.out.println(String.format(Locale.US,
                "discovery benchmark: naive=%d probes/%d ms, screening=%d probes/%d ms, "
                        + "saved %.1f%% probes, %.1fx faster wall clock (workers=4)",
                baselineCalls, baselineMs, adaptiveCalls, adaptiveMs, saved,
                (double) baselineMs / Math.max(1, adaptiveMs)));
        assertTrue("screening must issue fewer probes than the naive scan", adaptiveCalls < baselineCalls);
        assertTrue("screening must be faster than the naive scan: " + adaptiveMs + " vs " + baselineMs,
                adaptiveMs < baselineMs);
        assertTrue("expected a meaningful reduction, got " + saved + "%", saved >= 25);
    }
}
