package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ScanSessionTest {

    private static final TargetService TARGET = new TargetService("t", "Test", "web",
            Arrays.asList("one.example", "two.example"), 443);

    private static final BenchmarkConfig CONFIG =
            new BenchmarkConfig(false, 6, 800, 3, false, false, 0, "AUTO", null);

    private final List<ScanSession.ScreeningRow> events = new ArrayList<>();
    private final List<ScanSession.Progress> progress = new ArrayList<>();
    private final List<CountryVerdict> countries = new ArrayList<>();

    private ScanSession.Listener listener(final CountDownLatch finished,
                                          final AtomicReference<ScanSession.Outcome> outcome) {
        return new ScanSession.Listener() {
            @Override
            public void onLog(String level, String message) {
            }

            @Override
            public void onProgress(ScanSession.Progress value) {
                synchronized (progress) {
                    progress.add(value);
                }
            }

            @Override
            public void onRow(ScanSession.ScreeningRow row) {
                synchronized (events) {
                    events.add(row);
                }
            }

            @Override
            public void onCountry(Resolver resolver, CountryVerdict verdict) {
                synchronized (countries) {
                    countries.add(verdict);
                }
            }

            @Override
            public void onFinished(ScanSession.Outcome value) {
                outcome.set(value);
                finished.countDown();
            }
        };
    }

    private static TcpHandshake handshake(final double median) {
        return new TcpHandshake() {
            @Override
            public double medianMillis(String address, int port, int timeoutMs) {
                return median;
            }
        };
    }

    private static GeoSource fixedSource(String id, String code) {
        return new GeoSource() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public GeoAnswer lookup(String address) {
                return GeoAnswer.found(id, code);
            }
        };
    }

    private static CountryDetector detector(GeoSource... sources) {
        return new CountryDetector(Arrays.asList(sources), 3, 0, new CountryDetector.Sleeper() {
            @Override
            public void sleep(long ms) {
            }
        });
    }

    private static DiscoverySpec.Builder germany() {
        return DiscoverySpec.builder()
                .countries(new LinkedHashSet<>(Arrays.asList("DE")))
                .maxResolvers(4)
                .perCountry(4)
                .rangeCandidates(3)
                .screenSamples(2)
                .deepSamples(4)
                .detectCountries(false);
    }

    @Test
    public void screeningThenDeepeningProducesFullSampleSets() throws Exception {
        FakeProber prober = new FakeProber();
        ScanSession session = new ScanSession(prober, handshake(12.5),
                detector(fixedSource("a", "DE")), new CountryDirectory(), null);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ScanSession.Outcome> outcome = new AtomicReference<>();
        session.start(germany().build(), TARGET, CONFIG, listener(done, outcome));

        assertTrue("scan did not finish", done.await(20, TimeUnit.SECONDS));
        ScanSession.Outcome result = outcome.get();
        assertNotNull(result);
        assertFalse(result.cancelled);
        assertEquals(3, result.screened);
        assertEquals(3, result.answered);
        assertEquals(3, result.deepened);
        for (ScanSession.ScreeningRow row : result.rows) {
            assertEquals("screening + deep samples", 4, row.samples.size());
            assertEquals(ScanSession.Stage.DONE, row.stage);
            assertTrue(row.verified);
            assertEquals(12.5, row.tcpMs, 0.0001);
        }
        assertEquals(3, result.tcpMeasured);
        assertEquals(3, result.ranked.size());
        for (int i = 0; i < result.ranked.size(); i++) {
            assertEquals(i + 1, result.ranked.get(i).rank);
        }
        assertEquals("no ranked row may lack samples", 4,
                result.ranked.get(0).samples.size());
        assertTrue("live rows must be emitted", events.size() >= result.rows.size());
        assertTrue("a final done progress event is required",
                progress.get(progress.size() - 1).phase.equals("done"));
        assertTrue(result.csv().contains("resolver,address,country"));
        assertTrue(result.summary().contains("3 screened"));
    }

    @Test
    public void aPoorFirstSampleDoesNotEliminateAResolver() throws Exception {
        FakeProber prober = new FakeProber();
        prober.failFirstCacheBusted.add("192.0.2.53");
        DiscoverySpec spec = DiscoverySpec.builder()
                .countries(new LinkedHashSet<String>())
                .manual(Arrays.asList(new Resolver("Manual", "192.0.2.53", "manual", false)))
                .maxResolvers(1)
                .perCountry(1)
                .screenSamples(2)
                .deepSamples(4)
                .detectCountries(false)
                .mode(DiscoverySpec.Mode.COUNTRY_FIRST)
                .build();
        ScanSession session = new ScanSession(prober, handshake(0), null,
                new CountryDirectory(), null);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ScanSession.Outcome> outcome = new AtomicReference<>();
        session.start(spec, TARGET, CONFIG, listener(done, outcome));

        assertTrue(done.await(20, TimeUnit.SECONDS));
        ScanSession.Outcome result = outcome.get();
        assertEquals(1, result.rows.size());
        ScanSession.ScreeningRow row = result.rows.get(0);
        assertEquals("first lost datagram must not remove the candidate", 4, row.samples.size());
        assertEquals(1, row.failures);
        assertEquals(ScanSession.Stage.DONE, row.stage);
        assertFalse(result.ranked.isEmpty());
        // verify + 2 screening probes + 3 deep probes
        assertEquals(6, prober.calls("192.0.2.53"));
    }

    @Test
    public void stopClosesTheScanImmediatelyAndKeepsMeasuredRows() throws Exception {
        FakeProber prober = new FakeProber();
        prober.delayMs = 30;
        DiscoverySpec spec = DiscoverySpec.builder()
                .mode(DiscoverySpec.Mode.BALANCED)
                .countries(new LinkedHashSet<>(Arrays.asList("GLOBAL")))
                .ranges("198.18.0.0/24")
                .rangeCandidates(24)
                .maxResolvers(24)
                .perCountry(24)
                .screenSamples(1)
                .deepSamples(8)
                .detectCountries(false)
                .build();
        ScanSession session = new ScanSession(prober, handshake(0), null,
                new CountryDirectory(), null);
        CountDownLatch done = new CountDownLatch(1);
        final CountDownLatch firstRow = new CountDownLatch(1);
        AtomicReference<ScanSession.Outcome> outcome = new AtomicReference<>();
        ScanSession.Listener listener = listener(done, outcome);
        session.start(spec, TARGET, CONFIG, new ScanSession.Listener() {
            @Override
            public void onLog(String level, String message) {
            }

            @Override
            public void onProgress(ScanSession.Progress progress) {
            }

            @Override
            public void onRow(ScanSession.ScreeningRow row) {
                firstRow.countDown();
            }

            @Override
            public void onCountry(Resolver resolver, CountryVerdict verdict) {
            }

            @Override
            public void onFinished(ScanSession.Outcome value) {
                listener.onFinished(value);
            }
        });
        assertTrue(firstRow.await(10, TimeUnit.SECONDS));
        long start = System.currentTimeMillis();
        session.cancel();
        assertTrue("stop must finish quickly", done.await(5, TimeUnit.SECONDS));
        long elapsed = System.currentTimeMillis() - start;
        assertTrue("stop took " + elapsed + " ms", elapsed < 3000);
        ScanSession.Outcome result = outcome.get();
        assertTrue(result.cancelled);
        int measured = 0;
        for (ScanSession.ScreeningRow row : result.rows) {
            if (!row.samples.isEmpty()) measured++;
        }
        assertTrue("completed measurements must survive a stop", measured > 0);
        int callsAtFinish = prober.totalCalls();
        Thread.sleep(250);
        assertEquals("no probe may be scheduled after a stop",
                callsAtFinish, prober.totalCalls());
    }

    @Test
    public void pauseStopsNewProbesAndResumeContinues() throws Exception {
        FakeProber prober = new FakeProber();
        prober.delayMs = 12;
        DiscoverySpec spec = DiscoverySpec.builder()
                .mode(DiscoverySpec.Mode.BALANCED)
                .countries(new LinkedHashSet<>(Arrays.asList("GLOBAL")))
                .ranges("198.18.0.0/24")
                .rangeCandidates(12)
                .maxResolvers(12)
                .perCountry(12)
                .screenSamples(1)
                .deepSamples(4)
                .detectCountries(false)
                .build();
        ScanSession session = new ScanSession(prober, handshake(0), null,
                new CountryDirectory(), null);
        CountDownLatch done = new CountDownLatch(1);
        final CountDownLatch started = new CountDownLatch(1);
        AtomicReference<ScanSession.Outcome> outcome = new AtomicReference<>();
        ScanSession.Listener finish = listener(done, outcome);
        session.start(spec, TARGET, CONFIG, new ScanSession.Listener() {
            @Override
            public void onLog(String level, String message) {
            }

            @Override
            public void onProgress(ScanSession.Progress progress) {
                started.countDown();
            }

            @Override
            public void onRow(ScanSession.ScreeningRow row) {
            }

            @Override
            public void onCountry(Resolver resolver, CountryVerdict verdict) {
            }

            @Override
            public void onFinished(ScanSession.Outcome value) {
                finish.onFinished(value);
            }
        });
        assertTrue(started.await(10, TimeUnit.SECONDS));
        session.pause();
        Thread.sleep(120);
        int atPause = prober.totalCalls();
        Thread.sleep(300);
        int afterPause = prober.totalCalls();
        assertTrue("pause must stop scheduling (grew by " + (afterPause - atPause) + ")",
                afterPause - atPause <= 4);
        assertTrue(session.control().isPaused());
        session.resume();
        assertTrue(done.await(30, TimeUnit.SECONDS));
        assertFalse(outcome.get().cancelled);
        assertTrue(prober.totalCalls() > afterPause);
        for (ScanSession.ScreeningRow row : outcome.get().rows) {
            if (!row.samples.isEmpty()) assertEquals(4, row.samples.size());
        }
    }

    @Test
    public void aFinishedScanCanBeResumedFromItsCheckpoint() throws Exception {
        ScanCheckpoint.MemoryCheckpoint checkpoint = new ScanCheckpoint.MemoryCheckpoint();
        FakeProber prober = new FakeProber();
        CountryDirectory directory = new CountryDirectory();

        ScanSession first = new ScanSession(prober, handshake(0), null, directory, checkpoint);
        CountDownLatch firstDone = new CountDownLatch(1);
        AtomicReference<ScanSession.Outcome> firstOutcome = new AtomicReference<>();
        first.start(germany().build(), TARGET, CONFIG, listener(firstDone, firstOutcome));
        assertTrue(firstDone.await(20, TimeUnit.SECONDS));
        int callsAfterFirst = prober.totalCalls();

        FakeProber secondProber = new FakeProber();
        ScanSession second = new ScanSession(secondProber, handshake(0), null, directory, checkpoint);
        CountDownLatch secondDone = new CountDownLatch(1);
        AtomicReference<ScanSession.Outcome> secondOutcome = new AtomicReference<>();
        second.start(germany().build(), TARGET, CONFIG, listener(secondDone, secondOutcome));
        assertTrue(secondDone.await(20, TimeUnit.SECONDS));

        ScanSession.Outcome result = secondOutcome.get();
        assertTrue(result.notes.toString(), result.notes.toString().contains("resumed"));
        assertEquals(firstOutcome.get().rows.size(), result.rows.size());
        for (ScanSession.ScreeningRow row : result.rows) {
            assertEquals("checkpointed samples are reused", 4, row.samples.size());
        }
        assertTrue("resuming must not re-run every probe",
                secondProber.totalCalls() < callsAfterFirst);
    }

    @Test
    public void countryDetectionRunsThreeRepeatsPerResolverDuringTheScan() throws Exception {
        FakeProber prober = new FakeProber();
        CountryDirectory directory = new CountryDirectory();
        ScanSession session = new ScanSession(prober, handshake(0),
                detector(fixedSource("a", "DE"), fixedSource("b", "DE")), directory, null);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ScanSession.Outcome> outcome = new AtomicReference<>();
        session.start(germany().detectCountries(true).build(), TARGET, CONFIG,
                listener(done, outcome));

        assertTrue(done.await(30, TimeUnit.SECONDS));
        ScanSession.Outcome result = outcome.get();
        assertEquals(3, result.countriesDetected);
        assertEquals(3, directory.size());
        assertFalse(countries.isEmpty());
        CountryVerdict verdict = directory.get("46.182.19.48");
        assertNotNull(verdict);
        assertEquals(6, verdict.attempts.size());
        assertEquals(CountryVerdict.Confidence.HIGH, verdict.confidence);
    }

    private static GeoSource sleepingSource(final String id, final String code,
                                            final long delayMs) {
        return new GeoSource() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public GeoAnswer lookup(String address) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return GeoAnswer.unavailable(id, GeoSource.Kind.CANCELLED, "interrupted");
                }
                return GeoAnswer.found(id, code);
            }
        };
    }

    @Test
    public void countryDetectionSkipsCandidatesThatNeverAnswered() throws Exception {
        FakeProber prober = new FakeProber();
        prober.alwaysTimeout.add("192.0.2.99");
        final AtomicInteger lookups = new AtomicInteger();
        GeoSource counting = new GeoSource() {
            @Override
            public String id() {
                return "counted";
            }

            @Override
            public GeoAnswer lookup(String address) {
                lookups.incrementAndGet();
                return GeoAnswer.found("counted", "DE");
            }
        };
        DiscoverySpec spec = DiscoverySpec.builder()
                .countries(new LinkedHashSet<String>())
                .manual(Arrays.asList(new Resolver("Dead", "192.0.2.99", "manual", false)))
                .maxResolvers(1)
                .perCountry(1)
                .screenSamples(2)
                .deepSamples(3)
                .detectCountries(true)
                .build();
        CountryDirectory directory = new CountryDirectory();
        ScanSession session = new ScanSession(prober, handshake(0), detector(counting),
                directory, null);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ScanSession.Outcome> outcome = new AtomicReference<>();
        session.start(spec, TARGET, CONFIG, listener(done, outcome));

        assertTrue(done.await(20, TimeUnit.SECONDS));
        assertEquals("a dead candidate has no country to look up", 0, lookups.get());
        assertEquals(0, outcome.get().countriesDetected);
        assertEquals(0, directory.size());
    }

    @Test
    public void countryLookupsThatOutlastScreeningStillReachTheDirectory() throws Exception {
        FakeProber prober = new FakeProber();
        CountryDirectory directory = new CountryDirectory();
        ScanSession session = new ScanSession(prober, handshake(0),
                detector(sleepingSource("slow-a", "DE", 200),
                        sleepingSource("slow-b", "DE", 200)),
                directory, null);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ScanSession.Outcome> outcome = new AtomicReference<>();
        long began = System.currentTimeMillis();
        session.start(germany().detectCountries(true).build(), TARGET, CONFIG,
                listener(done, outcome));

        assertTrue("the scan must still finish", done.await(30, TimeUnit.SECONDS));
        ScanSession.Outcome result = outcome.get();
        assertEquals("deep testing is unaffected by country lookups", 3, result.deepened);
        for (ScanSession.ScreeningRow row : result.rows) {
            assertEquals(4, row.samples.size());
        }
        assertEquals("the drain keeps the verdicts the scan paid for",
                3, result.countriesDetected);
        assertEquals(3, directory.size());
        assertTrue("detection must not stall the scan for long",
                System.currentTimeMillis() - began < 20000);
    }

    @Test
    public void anEmptyPlanFinishesWithAnExplanation() throws Exception {
        FakeProber prober = new FakeProber();
        DiscoverySpec spec = DiscoverySpec.builder()
                .countries(new LinkedHashSet<>(Arrays.asList("ZZ")))
                .maxResolvers(4).build();
        ScanSession session = new ScanSession(prober, handshake(0), null,
                new CountryDirectory(), null);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ScanSession.Outcome> outcome = new AtomicReference<>();
        session.start(spec, TARGET, CONFIG, listener(done, outcome));
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertTrue(outcome.get().screened == 0);
        assertFalse(outcome.get().notes.isEmpty());
        assertEquals(0, prober.totalCalls());
    }
}
