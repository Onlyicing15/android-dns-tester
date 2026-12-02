package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The 2.3.0 country detector issued nine sequential HTTP lookups per resolver with no
 * deadline, which is why a scan could finish before its countries did. These tests pin
 * the properties that fix it: parallel sources, a hard per-resolver budget, typed
 * failures, cancellation and log lines that say what happened.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CountryDetectionReliabilityTest {

    private static final CountryDetector.Sleeper NO_SLEEP = new CountryDetector.Sleeper() {
        @Override
        public void sleep(long ms) {
        }
    };

    @Before
    public void clearLog() {
        LogBus.clear();
        HttpGeoSource.resetAbort();
    }

    private static GeoSource fixed(String id, String code) {
        return new GeoSource() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public GeoAnswer lookup(String address) {
                return code == null ? GeoAnswer.unavailable(id, "no data") : GeoAnswer.found(id, code);
            }
        };
    }

    private static GeoSource slow(String id, String code, long delayMs) {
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
                return code == null ? GeoAnswer.unavailable(id, "no data") : GeoAnswer.found(id, code);
            }
        };
    }

    private static GeoSource failing(String id, GeoSource.Kind kind, String detail) {
        return new GeoSource() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public GeoAnswer lookup(String address) {
                return GeoAnswer.unavailable(id, kind, detail);
            }
        };
    }

    private static CountryDetector detector(int repeats, long budgetMs, GeoSource... sources) {
        return new CountryDetector(Arrays.asList(sources), repeats, 0, budgetMs, NO_SLEEP);
    }

    @Test
    public void sourcesOfOneRepeatAreQueriedInParallel() {
        CountryDetector detector = detector(1, 5000,
                slow("a", "DE", 300), slow("b", "DE", 300), slow("c", "DE", 300));
        long began = System.nanoTime();
        CountryVerdict verdict = detector.detectAddress("185.95.218.42");
        long elapsedMs = (System.nanoTime() - began) / 1_000_000L;

        assertEquals(3, verdict.attempts.size());
        assertEquals(CountryVerdict.Confidence.HIGH, verdict.confidence);
        assertEquals("detected", verdict.outcome());
        assertTrue("sequential lookups would need 900 ms, took " + elapsedMs,
                elapsedMs < 850);
    }

    @Test
    public void theBudgetTruncatesInsteadOfLettingDetectionOutliveTheScan() {
        CountryDetector detector = detector(3, 700, slow("slow", "DE", 350));
        long began = System.nanoTime();
        CountryVerdict verdict = detector.detectAddress("185.95.218.42");
        long elapsedMs = (System.nanoTime() - began) / 1_000_000L;

        assertTrue("verdict must record that repeats were cut short", verdict.truncated);
        assertTrue("attempts=" + verdict.attempts.size(), verdict.attempts.size() < 3);
        assertTrue(verdict.known());
        assertTrue("a 700 ms budget must not take seconds, took " + elapsedMs,
                elapsedMs < 2500);
    }

    @Test
    public void aLookupThatNeverAnswersIsReportedAsATimeout() {
        CountryDetector detector = detector(1, 900, slow("hanging", "DE", 5000));
        long began = System.nanoTime();
        CountryVerdict verdict = detector.detectAddress("9.9.9.9");
        long elapsedMs = (System.nanoTime() - began) / 1_000_000L;

        assertEquals(GeoSource.Kind.TIMEOUT, verdict.attempts.get(0).kind);
        assertEquals("timeout", verdict.outcome());
        assertFalse(verdict.known());
        assertTrue("must not wait for the provider, took " + elapsedMs, elapsedMs < 4000);
        assertTrue(verdict.failureDetail().contains("hanging"));
        assertTrue(verdict.failureDetail().contains("timeout"));
    }

    @Test
    public void cancellingStopsBeforeAnyLookup() {
        final AtomicInteger calls = new AtomicInteger();
        GeoSource counting = new GeoSource() {
            @Override
            public String id() {
                return "counted";
            }

            @Override
            public GeoAnswer lookup(String address) {
                calls.incrementAndGet();
                return GeoAnswer.found("counted", "DE");
            }
        };
        CountryDetector detector = detector(3, 5000, counting);
        detector.cancel();
        CountryVerdict verdict = detector.detectAddress("1.1.1.1");

        assertEquals(0, calls.get());
        assertEquals("cancelled", verdict.outcome());
        assertFalse(verdict.known());
        assertEquals(GeoSource.Kind.CANCELLED, verdict.attempts.get(0).kind);
    }

    @Test
    public void everyFailureKeepsItsOwnClassification() {
        assertEquals("HTTP/API failure", detector(1, 2000,
                failing("a", GeoSource.Kind.HTTP, "HTTP 503")).detectAddress("1.1.1.1").outcome());
        assertEquals("parsing failure", detector(1, 2000,
                failing("a", GeoSource.Kind.PARSE, "not JSON")).detectAddress("1.1.1.1").outcome());
        assertEquals("no usable country result", detector(1, 2000,
                failing("a", GeoSource.Kind.NO_COUNTRY, "no country in response"))
                .detectAddress("1.1.1.1").outcome());
        assertEquals("no usable country result", detector(1, 2000,
                failing("a", GeoSource.Kind.PRIVATE, "private address"))
                .detectAddress("1.1.1.1").outcome());
        assertEquals("timeout", detector(1, 2000,
                failing("a", GeoSource.Kind.TIMEOUT, "no answer")).detectAddress("1.1.1.1").outcome());
    }

    @Test
    public void partialSourceFailureStillProducesAVerdictWithItsReason() {
        CountryVerdict verdict = detector(1, 3000,
                fixed("good", "DE"), failing("broken", GeoSource.Kind.HTTP, "HTTP 429"))
                .detectAddress("185.95.218.42");

        assertTrue(verdict.known());
        assertEquals("DE", verdict.countryCode);
        // One source answered once: usable, but not enough independent evidence for medium.
        assertEquals(CountryVerdict.Confidence.LOW, verdict.confidence);
        assertEquals(1, verdict.sourcesAnswered.size());
        assertTrue(verdict.failureDetail(), verdict.failureDetail().contains("HTTP 429"));
        assertTrue(verdict.failureDetail().contains("broken"));
    }

    @Test
    public void disagreementIsNeverPresentedAsCertainty() {
        CountryVerdict verdict = detector(3, 3000, fixed("a", "DE"), fixed("b", "FR"))
                .detectAddress("46.182.19.48");
        assertEquals(CountryVerdict.Consistency.DISAGREEMENT, verdict.consistency);
        assertEquals(CountryVerdict.Confidence.LOW, verdict.confidence);
        assertEquals("sources disagree", verdict.outcome());
        assertTrue(verdict.label().endsWith("low"));
    }

    @Test
    public void privateAddressesAreRecognisedBeforeAnyRequest() {
        assertTrue(HttpGeoSource.isNonPublic("192.168.1.1"));
        assertTrue(HttpGeoSource.isNonPublic("10.12.0.1"));
        assertTrue(HttpGeoSource.isNonPublic("172.16.5.4"));
        assertTrue(HttpGeoSource.isNonPublic("100.64.0.1"));
        assertTrue(HttpGeoSource.isNonPublic("127.0.0.1"));
        assertTrue(HttpGeoSource.isNonPublic("fe80::1"));
        assertTrue(HttpGeoSource.isNonPublic("fd00::1"));
        assertFalse(HttpGeoSource.isNonPublic("1.1.1.1"));
        assertFalse(HttpGeoSource.isNonPublic("8.8.8.8"));
        assertFalse(HttpGeoSource.isNonPublic("2606:4700:4700::1111"));
    }

    @Test
    public void theJsonCacheKeepsKindsAndTruncation() throws Exception {
        CountryVerdict original = detector(3, 500, slow("slow", "DE", 350))
                .detectAddress("185.95.218.42");
        assertTrue(original.truncated);
        CountryVerdict restored = CountryVerdict.fromJson(
                new JSONObject(original.toJson().toString()));

        assertNotNull(restored);
        assertTrue(restored.truncated);
        assertEquals(original.outcome(), restored.outcome());
        assertEquals(original.confidence, restored.confidence);
        assertEquals(original.attempts.size(), restored.attempts.size());
        for (int i = 0; i < original.attempts.size(); i++) {
            assertEquals(original.attempts.get(i).kind, restored.attempts.get(i).kind);
        }
    }

    @Test
    public void detectionWritesStartSourceAndCompletionLinesToTheLog() {
        detector(1, 3000, fixed("a", "DE"), failing("b", GeoSource.Kind.HTTP, "HTTP 500"))
                .detectAddress("185.95.218.42");
        String log = LogBus.dump();

        assertTrue(log, log.contains("country detect · 185.95.218.42"));
        assertTrue(log, log.contains("country source · 185.95.218.42 · a · DE"));
        assertTrue(log, log.contains("b · http failure (HTTP 500)"));
        assertTrue("completion line with country and confidence",
                log.contains("→ DE · low"));
        assertTrue("completion line with the failure reason",
                log.contains("HTTP 500"));
    }

    @Test
    public void anUnavailableResultLogsAWarningInsteadOfSilence() {
        detector(1, 2000, failing("a", GeoSource.Kind.HTTP, "HTTP 502"))
                .detectAddress("9.9.9.9");
        String log = LogBus.dump();
        assertTrue(log, log.contains("WARN  country detect · 9.9.9.9 → unknown · HTTP/API failure"));
    }

    @Test
    public void attemptsStayOrderedByRepeatThenSource() {
        List<GeoSource> sources = new ArrayList<>(Arrays.asList(
                fixed("a", "DE"), fixed("b", "DE"), fixed("c", "DE")));
        CountryDetector detector = new CountryDetector(sources, 2, 0, 3000, NO_SLEEP);
        CountryVerdict verdict = detector.detectAddress("1.1.1.1");
        assertEquals(6, verdict.attempts.size());
        for (int i = 0; i < 3; i++) {
            assertEquals(0, verdict.attempts.get(i).repeat);
            assertEquals(sources.get(i).id(), verdict.attempts.get(i).source);
        }
        for (int i = 3; i < 6; i++) {
            assertEquals(1, verdict.attempts.get(i).repeat);
        }
        assertEquals(Collections.singletonList("DE"),
                new ArrayList<>(verdict.counts().keySet()));
    }
}
