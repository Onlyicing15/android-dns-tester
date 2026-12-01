package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CountryDetectorTest {

    private static final CountryDetector.Sleeper NO_SLEEP = new CountryDetector.Sleeper() {
        @Override
        public void sleep(long ms) {
        }
    };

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

    private static GeoSource flaky(String id, String code) {
        return new GeoSource() {
            private int calls;

            @Override
            public String id() {
                return id;
            }

            @Override
            public GeoAnswer lookup(String address) {
                calls++;
                if (calls == 3) return GeoAnswer.unavailable(id, "rate limited");
                return GeoAnswer.found(id, code);
            }
        };
    }

    private CountryDetector detector(GeoSource... sources) {
        return new CountryDetector(Arrays.asList(sources), 3, 0, NO_SLEEP);
    }

    @Test
    public void repeatsEveryLookupThreeTimesPerSource() {
        CountryDetector detector = detector(fixed("a", "DE"), fixed("b", "DE"), fixed("c", "DE"));
        CountryVerdict verdict = detector.detectAddress("185.95.218.42");
        assertEquals(9, verdict.attempts.size());
        assertEquals(3, verdict.repeats);
        for (int repeat = 0; repeat < 3; repeat++) {
            int count = 0;
            for (CountryVerdict.Attempt attempt : verdict.attempts) {
                if (attempt.repeat == repeat) count++;
            }
            assertEquals(3, count);
        }
        assertEquals(CountryVerdict.Consistency.UNANIMOUS, verdict.consistency);
        assertEquals(CountryVerdict.Confidence.HIGH, verdict.confidence);
        assertEquals("DE", verdict.countryCode);
        assertEquals(3, verdict.sourcesAnswered.size());
        assertTrue(verdict.sourcesConflicting.isEmpty());
    }

    @Test
    public void singleSourceRepeatingIsUnanimousButOnlyMediumConfidence() {
        CountryVerdict verdict = detector(fixed("only", "FR")).detectAddress("80.67.169.12");
        assertEquals(CountryVerdict.Consistency.UNANIMOUS, verdict.consistency);
        assertEquals(CountryVerdict.Confidence.MEDIUM, verdict.confidence);
        assertEquals("FR", verdict.countryCode);
    }

    @Test
    public void disagreeingSourcesAreLowConfidenceAndRecorded() {
        CountryVerdict verdict = detector(fixed("a", "DE"), fixed("b", "FR"))
                .detectAddress("46.182.19.48");
        assertEquals(CountryVerdict.Consistency.DISAGREEMENT, verdict.consistency);
        assertEquals(CountryVerdict.Confidence.LOW, verdict.confidence);
        assertNotNull(verdict.countryCode);
        assertEquals(2, verdict.counts().size());
        assertFalse(verdict.sourcesConflicting.isEmpty());
        assertTrue(verdict.describe().contains("Sources that disagreed"));
    }

    @Test
    public void aClearMajorityWithOneOutlierIsMajorityConfidence() {
        CountryVerdict verdict = detector(fixed("a", "US"), fixed("b", "US"), flaky("c", "FR"))
                .detectAddress("64.6.64.6");
        assertEquals(CountryVerdict.Consistency.MAJORITY, verdict.consistency);
        assertEquals(CountryVerdict.Confidence.MEDIUM, verdict.confidence);
        assertEquals("US", verdict.countryCode);
        assertTrue(verdict.sourcesConflicting.contains("c"));
    }

    @Test
    public void noSourceAnsweringMeansUnknownNotAGuess() {
        CountryVerdict verdict = detector(fixed("a", null), fixed("b", null))
                .detectAddress("9.9.9.9");
        assertEquals(CountryVerdict.Consistency.UNAVAILABLE, verdict.consistency);
        assertEquals(CountryVerdict.Confidence.UNKNOWN, verdict.confidence);
        assertNull(verdict.countryCode);
        assertFalse(verdict.known());
        assertEquals("unknown", verdict.label());
    }

    @Test
    public void nonLiteralAddressIsRejectedWithoutLookups() {
        CountryVerdict verdict = detector(fixed("a", "DE")).detectAddress("dns.example.com");
        assertEquals(CountryVerdict.Confidence.UNKNOWN, verdict.confidence);
        assertTrue(verdict.attempts.get(0).detail.contains("literal"));
    }

    @Test
    public void verdictSurvivesJsonRoundTrip() throws Exception {
        CountryVerdict original = detector(fixed("a", "DE"), fixed("b", "FR"))
                .detectAddress("46.182.19.48");
        JSONObject json = original.toJson();
        CountryVerdict restored = CountryVerdict.fromJson(new JSONObject(json.toString()));
        assertNotNull(restored);
        assertEquals(original.address, restored.address);
        assertEquals(original.countryCode, restored.countryCode);
        assertEquals(original.consistency, restored.consistency);
        assertEquals(original.confidence, restored.confidence);
        assertEquals(original.attempts.size(), restored.attempts.size());
        assertEquals(original.sourcesAnswered.size(), restored.sourcesAnswered.size());
    }

    @Test
    public void directoryPersistsAndFiltersByCountry() {
        CountryDirectory directory = new CountryDirectory();
        CountryVerdict de = detector(fixed("a", "DE"), fixed("b", "DE"))
                .detectAddress("185.95.218.42");
        directory.put(de);
        Resolver resolver = new Resolver("DG", "185.95.218.42", "test", false);
        directory.apply(resolver);
        assertEquals("DE", resolver.countryCode);
        assertEquals("DE · high", resolver.countryLabel());

        Resolver unknown = new Resolver("Unknown", "192.0.2.1", "test", false);
        assertEquals(1, CountryDirectory.filterCountries(
                Arrays.asList(resolver, unknown), new java.util.HashSet<>(
                        Arrays.asList("DE"))).size());

        CountryDirectory reloaded = new CountryDirectory();
        reloaded.load(directory.toJson());
        assertEquals(1, reloaded.size());
        assertEquals("DE", reloaded.get("185.95.218.42").countryCode);
    }

    @Test
    public void failuresAreVisibleInTheRecordInsteadOfBeingHidden() {
        GeoSource failing = new GeoSource() {
            @Override
            public String id() {
                return "broken";
            }

            @Override
            public GeoAnswer lookup(String address) {
                throw new IllegalStateException("network down");
            }
        };
        CountryVerdict verdict = detector(failing, fixed("b", "CA")).detectAddress("76.76.2.0");
        List<String> details = new ArrayList<>();
        for (CountryVerdict.Attempt attempt : verdict.attempts) details.add(attempt.describe());
        assertTrue(details.toString(), details.toString().contains("network down"));
        assertTrue(verdict.describe().contains("broken"));
        assertEquals(CountryVerdict.Confidence.MEDIUM, verdict.confidence);
    }
}
