package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The cache policy, with an injected clock: no sleeping and no dependency on when the
 * suite happens to run.
 */
public class CountryExpiryTest {

    private static final long DAY = 24L * 60L * 60L * 1000L;
    private static final long NOW = 1_700_000_000_000L;

    private static CountryVerdict verdict(String code, CountryVerdict.Confidence confidence,
                                          CountryVerdict.Consistency consistency, long at) {
        List<CountryVerdict.Attempt> attempts = new ArrayList<>();
        attempts.add(new CountryVerdict.Attempt(0, "a", code, code != null, "",
                code == null ? GeoSource.Kind.HTTP : GeoSource.Kind.OK));
        return new CountryVerdict("1.1.1.1", code, code == null ? null
                : CountryCatalog.countryName(code), consistency, confidence,
                code == null ? new ArrayList<String>() : Arrays.asList("a"),
                consistency == CountryVerdict.Consistency.DISAGREEMENT
                        ? Arrays.asList("b") : new ArrayList<String>(),
                attempts, 1, at);
    }

    @Test
    public void highConfidenceIsFreshForThirtyDays() {
        CountryVerdict fresh = verdict("DE", CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW - 30 * DAY + 1000);
        CountryVerdict expired = verdict("DE", CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW - 31 * DAY);

        assertTrue(CountryExpiry.isFresh(fresh, NOW));
        assertEquals(CountryVerdict.Status.FRESH, fresh.statusAt(NOW));
        assertFalse(CountryExpiry.isFresh(expired, NOW));
        assertTrue(CountryExpiry.isStale(expired, NOW));
        assertEquals(CountryVerdict.Status.STALE, expired.statusAt(NOW));
        assertTrue("an expired record is eligible again", CountryExpiry.shouldRefresh(expired, NOW));
        assertFalse("a fresh record is never re-queried", CountryExpiry.shouldRefresh(fresh, NOW));
    }

    @Test
    public void lowConfidenceExpiresAfterSevenDays() {
        CountryVerdict week = verdict("FR", CountryVerdict.Confidence.LOW,
                CountryVerdict.Consistency.UNAVAILABLE, NOW - 7 * DAY);
        CountryVerdict older = verdict("FR", CountryVerdict.Confidence.LOW,
                CountryVerdict.Consistency.UNAVAILABLE, NOW - 8 * DAY);

        assertEquals(CountryExpiry.LOW_FRESH_MS, CountryExpiry.freshWindowMs(older));
        assertEquals(CountryVerdict.Status.STALE, week.statusAt(NOW));
        assertEquals(CountryVerdict.Status.STALE, older.statusAt(NOW));
        assertTrue(CountryExpiry.shouldRefresh(older, NOW));
    }

    @Test
    public void failedRecordsWaitSixHoursAndDisputedOnesADay() {
        CountryVerdict failed = verdict(null, CountryVerdict.Confidence.UNKNOWN,
                CountryVerdict.Consistency.UNAVAILABLE, NOW - 60 * 60 * 1000L);
        CountryVerdict failedOld = verdict(null, CountryVerdict.Confidence.UNKNOWN,
                CountryVerdict.Consistency.UNAVAILABLE, NOW - 7 * 60 * 60 * 1000L);
        CountryVerdict disputed = verdict("DE", CountryVerdict.Confidence.LOW,
                CountryVerdict.Consistency.DISAGREEMENT, NOW - 60 * 60 * 1000L);
        CountryVerdict disputedOld = verdict("DE", CountryVerdict.Confidence.LOW,
                CountryVerdict.Consistency.DISAGREEMENT, NOW - 25 * 60 * 60 * 1000L);

        assertEquals(CountryVerdict.Status.FAILED, failed.statusAt(NOW));
        assertFalse("inside the 6 h window", CountryExpiry.shouldRefresh(failed, NOW));
        assertTrue("past the 6 h window", CountryExpiry.shouldRefresh(failedOld, NOW));

        assertEquals(CountryVerdict.Status.DISPUTED, disputed.statusAt(NOW));
        assertFalse("inside the 1 day window", CountryExpiry.shouldRefresh(disputed, NOW));
        assertTrue("past the 1 day window", CountryExpiry.shouldRefresh(disputedOld, NOW));
        assertEquals("a disputed record never displays a country",
                null, disputed.displayCode(NOW));
    }

    @Test
    public void privateRecordsAreNeverQueriedAndNeverDisplayed() {
        CountryVerdict privateVerdict = new CountryVerdict("192.168.1.1", null, null,
                CountryVerdict.Consistency.UNAVAILABLE, CountryVerdict.Confidence.UNKNOWN,
                new ArrayList<String>(), new ArrayList<String>(),
                Collections.singletonList(new CountryVerdict.Attempt(0, "a", null, false,
                        "private", GeoSource.Kind.PRIVATE)), 1, NOW, false, null,
                CountryVerdict.Status.PRIVATE, "");
        assertEquals(CountryVerdict.Status.PRIVATE, privateVerdict.statusAt(NOW));
        assertFalse(CountryExpiry.shouldRefresh(privateVerdict, NOW));
        assertFalse(CountryExpiry.shouldRefresh(privateVerdict, NOW + 1000 * DAY));
        assertEquals(null, privateVerdict.displayCode(NOW));
    }

    @Test
    public void migrationDerivesStatusFromEvidenceAndTime() {
        CountryVerdict recent = verdict("DE", CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW - DAY);
        CountryVerdict old = verdict("FR", CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW - 40 * DAY);
        CountryVerdict split = verdict("SE", CountryVerdict.Confidence.LOW,
                CountryVerdict.Consistency.DISAGREEMENT, NOW - DAY);

        assertEquals(CountryVerdict.Status.FRESH, CountryExpiry.deriveStatus(recent, NOW));
        assertEquals(CountryVerdict.Status.STALE, CountryExpiry.deriveStatus(old, NOW));
        assertEquals(CountryVerdict.Status.DISPUTED, CountryExpiry.deriveStatus(split, NOW));
    }

    @Test
    public void stalenessIsExplainedInWordsNotJustDimmed() {
        CountryVerdict old = verdict("DE", CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW - 12 * DAY);
        String reason = CountryExpiry.staleReason(old, NOW);
        assertTrue(reason, reason.contains("12 days ago"));
        assertTrue(reason, reason.contains("30 days"));
    }

    @Test
    public void aFailedRefreshKeepsTheLastKnownCountryAsStale() {
        CountryVerdict valid = verdict("DE", CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW - DAY);
        CountryVerdict failure = verdict(null, CountryVerdict.Confidence.UNKNOWN,
                CountryVerdict.Consistency.UNAVAILABLE, NOW);
        CountryVerdict merged = CountryStore.merge(valid, failure, NOW);

        assertEquals("DE", merged.countryCode);
        assertEquals("Germany", merged.countryName);
        assertEquals(CountryVerdict.Status.STALE, merged.status);
        assertEquals(CountryVerdict.Status.STALE, merged.statusAt(NOW));
        assertEquals("DE", merged.displayCode(NOW));
        assertTrue(merged.lastError, merged.lastError.contains("http failure"));
        assertEquals("the failure moves the timestamp, not the country", NOW, merged.detectedAt);
    }
}
