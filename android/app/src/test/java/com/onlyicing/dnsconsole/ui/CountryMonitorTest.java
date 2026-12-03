package com.onlyicing.dnsconsole.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.onlyicing.dnsconsole.engine.CountryCatalog;
import com.onlyicing.dnsconsole.engine.CountryDirectory;
import com.onlyicing.dnsconsole.engine.CountryMonitor;
import com.onlyicing.dnsconsole.engine.CountryStore;
import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.GeoSource;
import com.onlyicing.dnsconsole.engine.LogBus;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The independent monitor: planning, reuse, skipping, cancellation and the guarantee that
 * it never becomes a background retry loop.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CountryMonitorTest {

    private static final long DAY = 24L * 60L * 60L * 1000L;
    private static final long NOW = 1_700_000_000_000L;

    private static final class MemorySink implements CountryStore.Sink {
        final Map<String, String> values = new LinkedHashMap<>();

        @Override
        public String read(String key) {
            return values.get(key);
        }

        @Override
        public void write(String key, String value) {
            values.put(key, value);
        }
    }

    private static CountryVerdict verdict(String address, String code,
                                          CountryVerdict.Consistency consistency,
                                          long at) {
        List<CountryVerdict.Attempt> attempts = new ArrayList<>();
        attempts.add(new CountryVerdict.Attempt(0, "a", code, code != null, "",
                code == null ? GeoSource.Kind.HTTP : GeoSource.Kind.OK));
        return new CountryVerdict(address, code, code == null ? null
                : CountryCatalog.countryName(code), consistency,
                code == null ? CountryVerdict.Confidence.UNKNOWN
                        : consistency == CountryVerdict.Consistency.DISAGREEMENT
                        ? CountryVerdict.Confidence.LOW : CountryVerdict.Confidence.HIGH,
                code == null ? new ArrayList<String>() : Arrays.asList("a"),
                new ArrayList<String>(), attempts, 1, at);
    }

    private CountryStore storeWith(CountryVerdict... verdicts) {
        CountryStore store = new CountryStore(new MemorySink());
        store.load(NOW);
        for (CountryVerdict verdict : verdicts) store.record(verdict, NOW);
        return store;
    }

    private static final class CountingLookup implements CountryMonitor.Lookup {
        final Map<String, AtomicInteger> calls = new LinkedHashMap<>();
        final String code;
        final boolean fail;

        CountingLookup(String code, boolean fail) {
            this.code = code;
            this.fail = fail;
        }

        @Override
        public CountryVerdict lookup(String address) {
            calls.computeIfAbsent(address, k -> new AtomicInteger()).incrementAndGet();
            return fail
                    ? verdict(address, null, CountryVerdict.Consistency.UNAVAILABLE, NOW)
                    : verdict(address, code, CountryVerdict.Consistency.UNANIMOUS, NOW);
        }

        int calls(String address) {
            AtomicInteger count = calls.get(address);
            return count == null ? 0 : count.get();
        }
    }

    @Before
    public void clearLog() {
        LogBus.clear();
    }

    @Test
    public void anAllFreshInputMakesZeroSourceCallsAndCountsAsReused() {
        CountryStore store = storeWith(
                verdict("1.1.1.1", "DE", CountryVerdict.Consistency.UNANIMOUS, NOW - DAY),
                verdict("8.8.8.8", "US", CountryVerdict.Consistency.UNANIMOUS, NOW - DAY));
        CountingLookup lookup = new CountingLookup("FR", false);
        CountryMonitor monitor = new CountryMonitor(store.directory(), lookup);

        CountryMonitor.Plan plan = monitor.plan(Arrays.asList("1.1.1.1", "8.8.8.8"), NOW, false);
        assertEquals(2, plan.total());
        assertEquals(0, plan.queued());
        assertEquals(2, plan.reusedCount());

        CountryMonitor.Progress done = monitor.run(plan, null, NOW);
        assertEquals(0, lookup.calls.size());
        assertEquals(0, done.processed);
        assertEquals(2, done.reused);
        assertEquals("processed + skipped + remaining == total",
                done.total, done.processed + done.skipped + done.remaining);
    }

    @Test
    public void thePlanSeparatesMissingStalePrivateAndFreshRecords() {
        CountryStore store = storeWith(
                verdict("1.1.1.1", "DE", CountryVerdict.Consistency.UNANIMOUS, NOW - 40 * DAY),
                verdict("8.8.8.8", "US", CountryVerdict.Consistency.UNANIMOUS, NOW - DAY));
        CountryMonitor monitor = new CountryMonitor(store.directory(),
                new CountingLookup("FR", false));

        CountryMonitor.Plan plan = monitor.plan(
                Arrays.asList("1.1.1.1", "8.8.8.8", "9.9.9.9", "192.168.1.1", "1.1.1.1"),
                NOW, false);

        assertEquals("duplicates collapse", 4, plan.total());
        assertTrue(plan.queue.contains("1.1.1.1"));
        assertTrue(plan.queue.contains("9.9.9.9"));
        assertTrue(plan.reused.contains("8.8.8.8"));
        assertTrue(plan.privateAddresses.contains("192.168.1.1"));
        assertEquals(2, plan.queued());
        assertEquals(1, plan.reusedCount());
        assertEquals("private and reused both count as skipped", 2, plan.skippedCount());
        assertTrue(plan.summary(), plan.summary().contains("1 private"));
    }

    @Test
    public void aDisputedRecordIsNotRetriedInsideItsWindowButIsAfterIt() {
        CountryVerdict disputed = verdict("1.1.1.1", "DE",
                CountryVerdict.Consistency.DISAGREEMENT, NOW - 60 * 60 * 1000L);
        CountryStore store = storeWith(disputed);
        CountryMonitor monitor = new CountryMonitor(store.directory(), new CountingLookup("FR", false));

        assertEquals("inside the 1 day window nothing is queued",
                0, monitor.plan(Arrays.asList("1.1.1.1"), NOW, false).queued());
        assertEquals("after the window it is eligible",
                1, monitor.plan(Arrays.asList("1.1.1.1"), NOW + 2 * DAY, false).queued());
    }

    @Test
    public void aFailingRefreshOfADisputedRecordLeavesItDisputed() {
        CountryVerdict disputed = verdict("1.1.1.1", "DE",
                CountryVerdict.Consistency.DISAGREEMENT, NOW - 2 * DAY);
        CountryStore store = storeWith(disputed);
        final AtomicInteger calls = new AtomicInteger();
        CountryMonitor monitor = new CountryMonitor(store.directory(),
                new CountryMonitor.Lookup() {
                    @Override
                    public CountryVerdict lookup(String address) {
                        calls.incrementAndGet();
                        List<CountryVerdict.Attempt> attempts = new ArrayList<>();
                        attempts.add(new CountryVerdict.Attempt(0, "a", "US", true, "",
                                GeoSource.Kind.OK));
                        return new CountryVerdict(address, "US", "United States",
                                CountryVerdict.Consistency.UNAVAILABLE,
                                CountryVerdict.Confidence.LOW, Arrays.asList("a"),
                                new ArrayList<String>(), attempts, 1, NOW);
                    }
                });

        CountryMonitor.Plan plan = monitor.plan(Arrays.asList("1.1.1.1"), NOW, false);
        assertEquals(1, plan.queued());
        monitor.run(plan, null, NOW);

        CountryVerdict stored = store.get("1.1.1.1");
        assertNotNull(stored);
        assertEquals("a still-conflicting answer does not resolve the dispute",
                CountryVerdict.Status.DISPUTED, stored.statusAt(NOW));
        assertNull("and never becomes a displayable country", stored.displayCode(NOW));
        assertEquals("queried at most once per run", 1, calls.get());
    }

    @Test
    public void theMonitorWorksWithNoBenchmarkAndReportsEveryCount() {
        CountryStore store = storeWith();
        CountingLookup lookup = new CountingLookup("DE", false);
        CountryMonitor monitor = new CountryMonitor(store.directory(), lookup);
        CountryMonitor.Plan plan = monitor.plan(Arrays.asList("1.1.1.1", "8.8.8.8", "192.168.0.1"),
                NOW, false);

        final CountryMonitor.Progress[] last = new CountryMonitor.Progress[1];
        final List<String> states = new ArrayList<>();
        CountryMonitor.Progress done = monitor.run(plan, new CountryMonitor.Listener() {
            @Override
            public void onProgress(CountryMonitor.Progress progress) {
                last[0] = progress;
            }

            @Override
            public void onVerdict(String address, CountryVerdict verdict, boolean cached) {
                states.add(address + "=" + verdict.statusAt(NOW));
            }

            @Override
            public void onFinished(CountryMonitor.Progress progress, boolean cancelled) {
            }
        }, NOW);

        assertEquals(3, done.total);
        assertEquals(2, done.processed);
        assertEquals(2, done.known);
        assertEquals(1, done.skipped);
        assertEquals(0, done.remaining);
        assertEquals(done.total, done.processed + done.skipped + done.remaining);
        assertEquals(2, states.size());
        assertNotNull(last[0]);
        assertEquals(2, lookup.calls.size());
        assertEquals("private addresses are never queried", 0, lookup.calls("192.168.0.1"));
        assertEquals("DE", store.get("1.1.1.1").countryCode);
    }

    @Test
    public void cancellingStopsNewLookupsAndKeepsFinishedOnes() {
        CountryStore store = storeWith();
        final AtomicInteger calls = new AtomicInteger();
        CountryMonitor monitor = new CountryMonitor(store.directory(),
                new CountryMonitor.Lookup() {
                    @Override
                    public CountryVerdict lookup(String address) {
                        calls.incrementAndGet();
                        return verdict(address, "DE", CountryVerdict.Consistency.UNANIMOUS, NOW);
                    }
                });
        CountryMonitor.Plan plan = monitor.plan(
                Arrays.asList("1.1.1.1", "8.8.8.8", "9.9.9.9"), NOW, false);

        CountryMonitor.Progress done = monitor.run(plan, new CountryMonitor.Listener() {
            @Override
            public void onProgress(CountryMonitor.Progress progress) {
                if (progress.processed == 1) monitor.cancel();
            }

            @Override
            public void onVerdict(String address, CountryVerdict verdict, boolean cached) {
            }

            @Override
            public void onFinished(CountryMonitor.Progress progress, boolean cancelled) {
            }
        }, NOW);

        assertTrue(done.cancelled);
        assertEquals("no lookup starts after cancel", 1, calls.get());
        assertEquals(1, done.processed);
        assertEquals("the finished verdict stays stored", "DE", store.get("1.1.1.1").countryCode);
        assertEquals(done.total, done.processed + done.skipped + done.remaining);
    }

    @Test
    public void aForcedPlanReQueriesEvenFreshRecords() {
        CountryStore store = storeWith(
                verdict("1.1.1.1", "DE", CountryVerdict.Consistency.UNANIMOUS, NOW - DAY));
        CountryMonitor monitor = new CountryMonitor(store.directory(), new CountingLookup("FR", false));

        assertEquals(0, monitor.plan(Arrays.asList("1.1.1.1"), NOW, false).queued());
        CountryMonitor.Plan forced = monitor.plan(Arrays.asList("1.1.1.1"), NOW, true);
        assertEquals(1, forced.queued());
        assertTrue(forced.summary().contains("forced refresh"));
    }

    @Test
    public void aFailedRunKeepsAStoredCountryInsteadOfErasingIt() {
        CountryStore store = storeWith(
                verdict("1.1.1.1", "DE", CountryVerdict.Consistency.UNANIMOUS, NOW - 40 * DAY));
        CountryMonitor monitor = new CountryMonitor(store.directory(), new CountingLookup(null, true));

        CountryMonitor.Plan plan = monitor.plan(Arrays.asList("1.1.1.1"), NOW, false);
        CountryMonitor.Progress done = monitor.run(plan, null, NOW);

        assertEquals(1, done.processed);
        assertEquals("a kept stale country counts as known", 1, done.known);
        assertEquals("DE", store.get("1.1.1.1").countryCode);
        assertEquals(CountryVerdict.Status.STALE, store.get("1.1.1.1").statusAt(NOW));
    }

    @Test
    public void plansAreIndependentOfAnyBenchmarkState() {
        CountryStore store = storeWith();
        CountryMonitor monitor = new CountryMonitor(store.directory(), new CountingLookup("DE", false));
        CountryMonitor.Plan plan = monitor.plan(Arrays.asList("1.1.1.1"), NOW, false);
        assertEquals("the monitor needs no run, session or engine", 1, plan.queued());
        assertFalse(monitor.isRunning());
    }
}
