package com.onlyicing.dnsconsole.engine;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Deterministic in-process prober for control-flow tests. It produces real
 * {@link ProbeOutcome} records and counts every call, but no packet leaves the process;
 * network behaviour is covered by the loopback tests instead.
 */
final class FakeProber implements BenchmarkEngine.Prober, Abortable {

    static final String ANSWER = "203.0.113.9";

    final Map<String, Double> latency = new ConcurrentHashMap<>();
    final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();
    final Map<String, AtomicInteger> busted = new ConcurrentHashMap<>();
    final Set<String> failFirstCacheBusted = ConcurrentHashMap.newKeySet();
    final Set<String> alwaysTimeout = ConcurrentHashMap.newKeySet();
    final AtomicInteger total = new AtomicInteger();
    final AtomicInteger verifyCalls = new AtomicInteger();

    volatile long delayMs;
    volatile double defaultLatency = 8;
    volatile boolean verifyFails;
    volatile boolean aborted;
    /** When > 0, addresses whose hash falls in the first slot never answer. */
    volatile int deadModulo;

    @Override
    public ProbeOutcome probe(Resolver resolver, String host, boolean cacheBust, BenchmarkConfig config) {
        if (aborted) return ProbeOutcome.connection("stopped by user");
        total.incrementAndGet();
        calls.computeIfAbsent(resolver.address, k -> new AtomicInteger()).incrementAndGet();
        if (delayMs > 0) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return ProbeOutcome.connection("interrupted");
            }
        }
        if (aborted) return ProbeOutcome.connection("stopped by user");
        if (!cacheBust) {
            verifyCalls.incrementAndGet();
            if (verifyFails) return ProbeOutcome.timeout();
            return ProbeOutcome.ok(1.0, ANSWER, 0);
        }
        int count = busted.computeIfAbsent(resolver.address, k -> new AtomicInteger())
                .incrementAndGet();
        if (failFirstCacheBusted.contains(resolver.address) && count == 1) {
            return ProbeOutcome.timeout();
        }
        if (alwaysTimeout.contains(resolver.address)) {
            return ProbeOutcome.timeout();
        }
        if (deadModulo > 0 && Math.floorMod(resolver.address.hashCode(), deadModulo) == 0) {
            return ProbeOutcome.timeout();
        }
        Double ms = latency.get(resolver.address);
        return ProbeOutcome.ok(ms == null ? defaultLatency : ms, ANSWER, 0);
    }

    int calls(String address) {
        AtomicInteger value = calls.get(address);
        return value == null ? 0 : value.get();
    }

    int totalCalls() {
        return total.get();
    }

    @Override
    public void abort() {
        aborted = true;
    }

    @Override
    public void closeAll() {
        // No sockets.
    }

    @Override
    public void reset() {
        aborted = false;
    }
}
