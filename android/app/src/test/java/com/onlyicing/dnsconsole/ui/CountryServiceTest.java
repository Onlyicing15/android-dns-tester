package com.onlyicing.dnsconsole.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.onlyicing.dnsconsole.engine.CountryDetector;
import com.onlyicing.dnsconsole.engine.CountryDirectory;
import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.GeoSource;
import com.onlyicing.dnsconsole.engine.LogBus;
import com.onlyicing.dnsconsole.engine.Resolver;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The service that was missing in 2.3.0: the benchmark path never asked for a country, so
 * the country column and filter stayed empty. These tests drive the real service with
 * deterministic sources.
 */
public class CountryServiceTest {

    private static final CountryDetector.Sleeper NO_SLEEP = new CountryDetector.Sleeper() {
        @Override
        public void sleep(long ms) {
        }
    };

    private static final class CountingSource implements GeoSource {
        final String id;
        final String code;
        final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();

        CountingSource(String id, String code) {
            this.id = id;
            this.code = code;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public GeoAnswer lookup(String address) {
            calls.computeIfAbsent(address, k -> new AtomicInteger()).incrementAndGet();
            return code == null ? GeoAnswer.unavailable(id, "no data") : GeoAnswer.found(id, code);
        }

        int calls(String address) {
            AtomicInteger value = calls.get(address);
            return value == null ? 0 : value.get();
        }
    }

    @Before
    public void clearLog() {
        LogBus.clear();
    }

    private static CountryDetector detector(GeoSource... sources) {
        return new CountryDetector(Arrays.asList(sources), 3, 0, 5000, NO_SLEEP);
    }

    private final AtomicInteger finishedKnown = new AtomicInteger(-1);
    private final AtomicInteger finishedUnknown = new AtomicInteger(-1);
    private final AtomicBoolean finishedCancelled = new AtomicBoolean();

    private CountryService.Listener listener(final CountDownLatch done,
                                             final List<String> verdicts,
                                             final AtomicInteger startedTotal,
                                             final AtomicInteger startedCached) {
        return new CountryService.Listener() {
            @Override
            public void onStart(int total, int cached) {
                startedTotal.set(total);
                startedCached.set(cached);
            }

            @Override
            public void onVerdict(Resolver resolver, CountryVerdict verdict, boolean cached) {
                synchronized (verdicts) {
                    verdicts.add(resolver.address + "=" + verdict.label()
                            + (cached ? " (cached)" : ""));
                }
            }

            @Override
            public void onFinished(int known, int unknown, boolean cancelled) {
                finishedKnown.set(known);
                finishedUnknown.set(unknown);
                finishedCancelled.set(cancelled);
                done.countDown();
            }
        };
    }

    @Test
    public void detectsEveryResolverAndAppliesTheCountry() throws Exception {
        CountingSource source = new CountingSource("a", "DE");
        CountingSource second = new CountingSource("b", "DE");
        CountryDirectory directory = new CountryDirectory();
        CountryService service = new CountryService(directory, detector(source, second));
        Resolver one = new Resolver("One", "1.1.1.1", "test", false);
        Resolver two = new Resolver("Two", "8.8.8.8", "test", false);

        CountDownLatch done = new CountDownLatch(1);
        List<String> verdicts = Collections.synchronizedList(new ArrayList<String>());
        AtomicInteger total = new AtomicInteger();
        AtomicInteger cached = new AtomicInteger();
        service.start(Arrays.asList(one, two), listener(done, verdicts, total, cached));

        assertTrue("service did not finish", done.await(10, TimeUnit.SECONDS));
        assertEquals(2, total.get());
        assertEquals(0, cached.get());
        assertEquals(2, finishedKnown.get());
        assertEquals(0, finishedUnknown.get());
        assertFalse(finishedCancelled.get());
        assertEquals("DE", one.countryCode);
        assertEquals("high", one.countryConfidence);
        assertEquals("DE", two.countryCode);
        assertEquals(2, directory.size());
        assertEquals(2, verdicts.size());
        assertFalse(service.isRunning());
        assertEquals("one call per repeat for this source", 3, source.calls("1.1.1.1"));
        assertEquals(3, second.calls("1.1.1.1"));
        assertTrue(LogBus.dump().contains("country detection started"));
    }

    @Test
    public void cachedVerdictsAreReusedWithoutAnotherLookup() throws Exception {
        CountingSource source = new CountingSource("a", "DE");
        CountryDirectory directory = new CountryDirectory();
        CountryService service = new CountryService(directory, detector(source));
        Resolver cachedResolver = new Resolver("Cached", "1.1.1.1", "test", false);
        Resolver fresh = new Resolver("Fresh", "8.8.8.8", "test", false);
        // Seeded through an unrelated source so the counting one stays at zero for it.
        directory.put(detector(new CountingSource("warm", "DE")).detectAddress("1.1.1.1"));

        CountDownLatch done = new CountDownLatch(1);
        List<String> verdicts = Collections.synchronizedList(new ArrayList<String>());
        AtomicInteger total = new AtomicInteger();
        AtomicInteger cached = new AtomicInteger();
        service.start(Arrays.asList(cachedResolver, fresh),
                listener(done, verdicts, total, cached));

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(1, cached.get());
        assertEquals("the cached address must not be looked up again", 0,
                source.calls("1.1.1.1"));
        assertEquals("DE", cachedResolver.countryCode);
        assertEquals(3, source.calls("8.8.8.8"));
        assertTrue(verdicts.toString(), verdicts.get(0).contains("(cached)"));
    }

    @Test
    public void theBatchIsCappedAtTheRequestedLimit() throws Exception {
        CountryDirectory directory = new CountryDirectory();
        CountryService service = new CountryService(directory,
                detector(new CountingSource("a", "DE")));
        List<Resolver> resolvers = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            resolvers.add(new Resolver("R" + i, "1.1.1." + i, "test", false));
        }
        CountDownLatch done = new CountDownLatch(1);
        List<String> verdicts = Collections.synchronizedList(new ArrayList<String>());
        service.start(resolvers, 2, listener(done, verdicts, new AtomicInteger(),
                new AtomicInteger()));

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(2, verdicts.size());
        assertEquals(2, directory.size());
    }

    @Test
    public void aSecondStartWhileRunningIsIgnored() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        GeoSource blocking = new GeoSource() {
            @Override
            public String id() {
                return "blocking";
            }

            @Override
            public GeoAnswer lookup(String address) {
                entered.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return GeoAnswer.found("blocking", "DE");
            }
        };
        CountryService service = new CountryService(new CountryDirectory(), detector(blocking));
        CountDownLatch done = new CountDownLatch(1);
        List<String> verdicts = Collections.synchronizedList(new ArrayList<String>());
        service.start(Collections.singletonList(new Resolver("One", "1.1.1.1", "t", false)),
                listener(done, verdicts, new AtomicInteger(), new AtomicInteger()));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        assertTrue(service.isRunning());

        service.start(Collections.singletonList(new Resolver("Two", "8.8.8.8", "t", false)),
                listener(new CountDownLatch(1), verdicts, new AtomicInteger(),
                        new AtomicInteger()));
        release.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(1, verdicts.size());
        assertTrue(LogBus.dump().contains("already running"));
    }

    @Test
    public void cancellingKeepsFinishedVerdictsAndReportsTheStop() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        GeoSource blocking = new GeoSource() {
            @Override
            public String id() {
                return "blocking";
            }

            @Override
            public GeoAnswer lookup(String address) {
                entered.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return GeoAnswer.unavailable("blocking", GeoSource.Kind.CANCELLED,
                            "cancelled");
                }
                return GeoAnswer.found("blocking", "DE");
            }
        };
        CountryDirectory directory = new CountryDirectory();
        CountryService service = new CountryService(directory, detector(blocking));
        CountDownLatch done = new CountDownLatch(1);
        List<String> verdicts = Collections.synchronizedList(new ArrayList<String>());
        service.start(Arrays.asList(new Resolver("One", "1.1.1.1", "t", false),
                        new Resolver("Two", "8.8.8.8", "t", false)),
                listener(done, verdicts, new AtomicInteger(), new AtomicInteger()));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        service.cancel();
        release.countDown();

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertTrue(finishedCancelled.get());
        assertFalse(service.isRunning());
        assertTrue(LogBus.dump().contains("cancel requested"));
    }

    @Test
    public void forceRefreshReQueriesEvenAFreshStoredRow() throws Exception {
        CountingSource source = new CountingSource("a", "FR");
        CountryDirectory directory = new CountryDirectory();
        CountryService service = new CountryService(directory, detector(source));
        directory.put(detector(new CountingSource("warm", "DE")).detectAddress("1.1.1.1"));
        Resolver resolver = new Resolver("Cached", "1.1.1.1", "test", false);
        assertEquals("the seeded record is reused by a normal run", 0, source.calls("1.1.1.1"));

        CountDownLatch done = new CountDownLatch(1);
        List<String> verdicts = Collections.synchronizedList(new ArrayList<String>());
        service.start(Collections.singletonList(resolver), 64, true,
                listener(done, verdicts, new AtomicInteger(), new AtomicInteger()));

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals("a forced refresh must re-query", 3, source.calls("1.1.1.1"));
        assertEquals("FR", resolver.countryCode);
        assertEquals("FR", directory.get("1.1.1.1").countryCode);
    }

    @Test
    public void progressCountsReconcileAndPrivateAddressesAreSkipped() throws Exception {
        CountingSource source = new CountingSource("a", "DE");
        CountryService service = new CountryService(new CountryDirectory(), detector(source));
        Resolver publicRow = new Resolver("Pub", "1.1.1.1", "t", false);
        Resolver privateRow = new Resolver("Priv", "192.168.1.1", "t", false);
        final int[] last = {-1, -1, -1, -1, -1};
        CountDownLatch done = new CountDownLatch(1);
        service.start(Arrays.asList(publicRow, privateRow), 64, false,
                new CountryService.Listener() {
                    @Override
                    public void onStart(int total, int cached) {
                    }

                    @Override
                    public void onVerdict(Resolver resolver, CountryVerdict verdict,
                                          boolean cached) {
                    }

                    @Override
                    public void onFinished(int known, int unknown, boolean cancelled) {
                        done.countDown();
                    }

                    @Override
                    public void onProgress(int processed, int total, int known, int unknown,
                                           int failed, int skipped, int remaining) {
                        last[0] = processed;
                        last[1] = total;
                        last[2] = skipped;
                        last[3] = remaining;
                        last[4] = known;
                    }
                });

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(2, last[1]);
        assertEquals(1, last[0]);
        assertEquals("the private row counts as skipped", 1, last[2]);
        assertEquals(0, last[3]);
        assertEquals(1, last[4]);
        assertEquals(last[1], last[0] + last[2] + last[3]);
        assertEquals("no request is made for a private address", 0,
                source.calls("192.168.1.1"));
        assertEquals(Resolver.STATUS_PRIVATE, privateRow.countryStatus);
    }

    @Test
    public void anEmptyListFinishesImmediatelyInsteadOfStartingAThread() {
        CountryService service = new CountryService(new CountryDirectory(),
                detector(new CountingSource("a", "DE")));
        CountDownLatch done = new CountDownLatch(1);
        service.start(Collections.<Resolver>emptyList(), listener(done,
                Collections.synchronizedList(new ArrayList<String>()),
                new AtomicInteger(), new AtomicInteger()));
        assertEquals(0, done.getCount());
        assertFalse(service.isRunning());
        assertTrue(LogBus.dump().contains("not started"));
    }
}
