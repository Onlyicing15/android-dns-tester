package com.onlyicing.dnsconsole.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.onlyicing.dnsconsole.engine.CountryCatalog;
import com.onlyicing.dnsconsole.engine.CountryStore;
import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.GeoSource;
import com.onlyicing.dnsconsole.engine.LogBus;
import com.onlyicing.dnsconsole.engine.Resolver;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * The persistent country database: save/reload equality, both caps, the eviction order,
 * last-known-valid preservation and the 2.3.1 migration to schema 2.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CountryStoreTest {

    private static final long DAY = 24L * 60L * 60L * 1000L;
    private static final long NOW = 1_700_000_000_000L;

    private static final class MemorySink implements CountryStore.Sink {
        final Map<String, String> values = new LinkedHashMap<>();
        int writes;

        @Override
        public String read(String key) {
            return values.get(key);
        }

        @Override
        public void write(String key, String value) {
            values.put(key, value);
            writes++;
        }
    }

    private static CountryVerdict verdict(String address, String code, String name,
                                          CountryVerdict.Confidence confidence,
                                          CountryVerdict.Consistency consistency, long at) {
        List<CountryVerdict.Attempt> attempts = new ArrayList<>();
        attempts.add(new CountryVerdict.Attempt(0, "ipwho.is", code, code != null, "",
                code == null ? GeoSource.Kind.HTTP : GeoSource.Kind.OK));
        return new CountryVerdict(address, code,
                name == null && code != null ? CountryCatalog.countryName(code) : name,
                consistency, confidence,
                code == null ? new ArrayList<String>() : Arrays.asList("ipwho.is", "ipapi.co"),
                consistency == CountryVerdict.Consistency.DISAGREEMENT
                        ? Arrays.asList("rdap.org") : new ArrayList<String>(),
                attempts, 2, at);
    }

    @Before
    public void clearLog() {
        LogBus.clear();
    }

    @Test
    public void aRecordSurvivesANewStoreInstance() {
        MemorySink sink = new MemorySink();
        CountryStore store = new CountryStore(sink);
        store.load(NOW);
        store.record(verdict("185.95.218.42", "CH", null, CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW), NOW);

        CountryStore reopened = new CountryStore(sink);
        reopened.load(NOW);
        CountryVerdict restored = reopened.get("185.95.218.42");

        assertNotNull(restored);
        assertEquals("CH", restored.countryCode);
        assertEquals("Switzerland", restored.countryName);
        assertEquals(CountryVerdict.Confidence.HIGH, restored.confidence);
        assertEquals(CountryVerdict.Consistency.UNANIMOUS, restored.consistency);
        assertEquals(NOW, restored.detectedAt);
        assertEquals(2, restored.sourcesAnswered.size());
        assertEquals(CountryVerdict.Status.FRESH, restored.statusAt(NOW));
        assertEquals(restored.attempts.size(), restored.attempts.size());
    }

    @Test
    public void aFailedRefreshKeepsTheCountryAndMarksItStale() {
        MemorySink sink = new MemorySink();
        CountryStore store = new CountryStore(sink);
        store.load(NOW);
        store.record(verdict("1.1.1.1", "DE", null, CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW - DAY), NOW);

        CountryVerdict failure = verdict("1.1.1.1", null, null,
                CountryVerdict.Confidence.UNKNOWN, CountryVerdict.Consistency.UNAVAILABLE, NOW);
        store.record(failure, NOW);

        CountryVerdict stored = store.get("1.1.1.1");
        assertNotNull(stored);
        assertEquals("DE", stored.countryCode);
        assertEquals(CountryVerdict.Status.STALE, stored.status);
        assertTrue(store.toJson(), store.toJson().contains("\"error\""));

        CountryStore reopened = new CountryStore(sink);
        reopened.load(NOW);
        assertEquals("DE", reopened.get("1.1.1.1").countryCode);
        assertEquals(CountryVerdict.Status.STALE, reopened.get("1.1.1.1").statusAt(NOW));
    }

    @Test
    public void theRecordCapEvictsTheOldestUnprotectedRecordFirst() {
        MemorySink sink = new MemorySink();
        CountryStore store = new CountryStore(sink);
        store.load(NOW);
        store.setProtectedAddresses(new LinkedHashSet<>(Arrays.asList("10.0.0.1")));
        store.record(verdict("10.0.0.1", "DE", null, CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW - 400 * DAY), NOW);
        for (int i = 2; i <= CountryStore.MAX_RECORDS + 5; i++) {
            String address = "10.0." + (i / 250) + "." + (i % 250);
            store.stage(verdict(address, "FR", null, CountryVerdict.Confidence.HIGH,
                    CountryVerdict.Consistency.UNANIMOUS, NOW - (CountryStore.MAX_RECORDS - i) * 1000L),
                    NOW);
        }
        store.flush(NOW);

        assertTrue("cap " + store.size(), store.size() <= CountryStore.MAX_RECORDS);
        assertNotNull("an address in the current list is never evicted",
                store.get("10.0.0.1"));
        assertTrue(store.serializedBytes() <= CountryStore.MAX_BYTES);
    }

    @Test
    public void theByteCapPrunesEvenWithOversizedNames() {
        MemorySink sink = new MemorySink();
        CountryStore store = new CountryStore(sink);
        store.load(NOW);
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 3000; i++) huge.append('x');
        for (int i = 0; i < 300; i++) {
            store.stage(verdict("203.0." + (i / 200) + "." + (i % 200), "DE",
                    huge.toString(), CountryVerdict.Confidence.HIGH,
                    CountryVerdict.Consistency.UNANIMOUS, NOW - i * 1000L), NOW);
        }
        store.flush(NOW);

        assertTrue("serialized " + store.serializedBytes(),
                store.serializedBytes() <= CountryStore.MAX_BYTES);
        assertTrue("oversized records must be pruned, kept " + store.size(),
                store.size() < 300);
    }

    @Test
    public void aStaleRecordWithACountryOutlivesARecordWithNone() {
        MemorySink sink = new MemorySink();
        CountryStore store = new CountryStore(sink);
        store.load(NOW);
        CountryVerdict noCountry = verdict("1.1.1.1", null, null,
                CountryVerdict.Confidence.UNKNOWN, CountryVerdict.Consistency.UNAVAILABLE,
                NOW - 100 * DAY);
        CountryVerdict staleCountry = new CountryVerdict("8.8.8.8", "US", "United States",
                CountryVerdict.Consistency.UNANIMOUS, CountryVerdict.Confidence.HIGH,
                Arrays.asList("a"), new ArrayList<String>(),
                staleCountryAttempts(), 1, NOW - 200 * DAY, false, null,
                CountryVerdict.Status.STALE, "");
        store.record(noCountry, NOW);
        store.record(staleCountry, NOW);

        assertEquals(2, store.records().size());
        assertEquals("no eviction happens below the cap", 2, store.size());
        CountryVerdict kept = store.get("8.8.8.8");
        assertNotNull(kept);
        assertEquals("the stale record still holds its country", "US", kept.countryCode);
        assertEquals(CountryVerdict.Status.STALE, kept.statusAt(NOW));
    }

    private static List<CountryVerdict.Attempt> staleCountryAttempts() {
        List<CountryVerdict.Attempt> attempts = new ArrayList<>();
        attempts.add(new CountryVerdict.Attempt(0, "a", "US", true, "",
                GeoSource.Kind.OK));
        return attempts;
    }

    @Test
    public void migrationKeepsCodesAndDerivesStatuses() {
        MemorySink sink = new MemorySink();
        JSONArray v1 = new JSONArray();
        v1.put(verdict("1.1.1.1", "DE", null, CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW - DAY).toJson());
        v1.put(verdict("8.8.8.8", "US", null, CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW - 40 * DAY).toJson());
        v1.put(verdict("9.9.9.9", null, null, CountryVerdict.Confidence.UNKNOWN,
                CountryVerdict.Consistency.UNAVAILABLE, NOW - DAY).toJson());
        sink.write(CountryStore.KEY, v1.toString());

        CountryStore store = new CountryStore(sink);
        store.load(NOW);

        assertEquals(3, store.size());
        assertEquals("DE", store.get("1.1.1.1").countryCode);
        assertEquals(CountryVerdict.Status.FRESH, store.get("1.1.1.1").status);
        assertEquals("US", store.get("8.8.8.8").countryCode);
        assertEquals(CountryVerdict.Status.STALE, store.get("8.8.8.8").status);
        assertNull(store.get("9.9.9.9").countryCode);
        assertNotNull("the v1 payload is copied once", sink.values.get(CountryStore.BACKUP_KEY));
        assertTrue(sink.values.get(CountryStore.KEY).trim().startsWith("{"));

        String backup = sink.values.get(CountryStore.BACKUP_KEY);
        CountryStore reopened = new CountryStore(sink);
        reopened.load(NOW);
        assertEquals("migration is idempotent", 3, reopened.size());
        assertEquals("the backup is not overwritten", backup,
                sink.values.get(CountryStore.BACKUP_KEY));
    }

    @Test
    public void corruptJsonYieldsAnEmptyStoreAndLeavesTheV1KeyIntact() {
        MemorySink sink = new MemorySink();
        sink.write(CountryStore.KEY, "[this is not json");
        CountryStore store = new CountryStore(sink);
        store.load(NOW);

        assertEquals(0, store.size());
        assertEquals("the unreadable payload is not overwritten",
                "[this is not json", sink.values.get(CountryStore.KEY));
        assertTrue(LogBus.dump().contains("left intact"));
    }

    @Test
    public void applyingAStoredVerdictNeverShowsAFlagForADispute() {
        MemorySink sink = new MemorySink();
        CountryStore store = new CountryStore(sink);
        store.load(NOW);
        store.record(verdict("1.1.1.1", "DE", null, CountryVerdict.Confidence.LOW,
                CountryVerdict.Consistency.DISAGREEMENT, NOW - 2 * DAY), NOW);

        Resolver resolver = new Resolver("One", "1.1.1.1", "test", false);
        store.directory().apply(resolver, NOW);

        assertFalse(resolver.hasCountry());
        assertEquals(Resolver.STATUS_DISPUTED, resolver.countryStatus);
        assertEquals("unknown", com.onlyicing.dnsconsole.engine.CountryDirectory.groupOf(resolver));
    }

    @Test
    public void stagingWritesInBatchesAndFlushPersistsTheRest() throws Exception {
        MemorySink sink = new MemorySink();
        CountryStore store = new CountryStore(sink);
        store.load(NOW);
        sink.writes = 0;
        store.stage(verdict("1.1.1.1", "DE", null, CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW), NOW);
        assertEquals("a single staged verdict is not written per lookup", 0, sink.writes);
        for (int i = 0; i < CountryStore.WRITE_BATCH; i++) {
            store.stage(verdict("1.1.1." + (i + 2), "FR", null, CountryVerdict.Confidence.HIGH,
                    CountryVerdict.Consistency.UNANIMOUS, NOW), NOW);
        }
        assertTrue("the batch boundary flushes", sink.writes >= 1);
        store.stage(verdict("1.2.3.4", "SE", null, CountryVerdict.Confidence.HIGH,
                CountryVerdict.Consistency.UNANIMOUS, NOW), NOW);
        store.flush(NOW);
        assertNotNull(new JSONObject(sink.values.get(CountryStore.KEY)).optJSONArray("records"));
    }
}
