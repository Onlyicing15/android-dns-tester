package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plans and runs one country-monitor batch, independent of any benchmark.
 *
 * <p>Pure Java: no Android imports and no threads of its own. The caller owns the daemon
 * thread and the UI; this class decides what to query, applies the store's last-known-valid
 * rules to every answer, and reports exact counts. Nothing here schedules a lookup on a
 * timer — every batch is one the user started.</p>
 *
 * <p>Counting invariant, asserted by the tests: {@code processed + skipped + remaining
 * == total}, where {@code skipped} includes reused and private addresses (reported
 * separately as {@code reused}).</p>
 */
public final class CountryMonitor {

    /** One lookup for one address; the app backs this with {@link CountryDetector}. */
    public interface Lookup {
        CountryVerdict lookup(String address);
    }

    public interface Listener {
        void onProgress(Progress progress);

        void onVerdict(String address, CountryVerdict verdict, boolean cached);

        void onFinished(Progress progress, boolean cancelled);
    }

    /** What a run would do, shown before any request is made. */
    public static final class Plan {
        public final List<String> queue = new ArrayList<>();
        public final List<String> reused = new ArrayList<>();
        public final List<String> skipped = new ArrayList<>();
        public final List<String> privateAddresses = new ArrayList<>();
        public final List<String> candidates = new ArrayList<>();
        public final boolean forced;

        Plan(boolean forced) {
            this.forced = forced;
        }

        public int total() {
            return candidates.size();
        }

        public int queued() {
            return queue.size();
        }

        public int reusedCount() {
            return reused.size();
        }

        public int skippedCount() {
            return skipped.size() + reused.size();
        }

        /** Human plan line: "12 total · 3 to check · 5 reused · 4 skipped (2 private)". */
        public String summary() {
            String line = total() + " total · " + queued() + " to check · "
                    + reused.size() + " reused · " + skipped.size() + " skipped";
            if (!privateAddresses.isEmpty()) line += " (" + privateAddresses.size() + " private)";
            if (forced) line += " · forced refresh";
            return line;
        }
    }

    /** Live counters for the monitor dialog. */
    public static final class Progress {
        public final int processed;
        public final int total;
        public final int known;
        public final int unknown;
        public final int failed;
        public final int skipped;
        public final int remaining;
        public final int reused;
        public final boolean cancelled;

        Progress(int processed, int total, int known, int unknown, int failed, int skipped,
                 int remaining, int reused, boolean cancelled) {
            this.processed = processed;
            this.total = total;
            this.known = known;
            this.unknown = unknown;
            this.failed = failed;
            this.skipped = skipped;
            this.remaining = remaining;
            this.reused = reused;
            this.cancelled = cancelled;
        }

        public String summary() {
            return processed + "/" + total + " processed · " + known + " known · "
                    + failed + " failed · " + skipped + " skipped · " + remaining + " remaining"
                    + (reused > 0 ? " · " + reused + " reused" : "")
                    + (cancelled ? " · cancelled" : "");
        }
    }

    private final CountryDirectory directory;
    private final Lookup lookup;
    private volatile boolean cancelled;
    private volatile boolean running;

    public CountryMonitor(CountryDirectory directory, Lookup lookup) {
        this.directory = directory;
        this.lookup = lookup;
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isCancelled() {
        return cancelled;
    }

    public void cancel() {
        cancelled = true;
    }

    /** A normal (non-forced) plan at the current time. */
    public Plan plan(List<String> addresses) {
        return plan(addresses, System.currentTimeMillis(), false);
    }

    /** A forced plan: every eligible address is re-queried regardless of freshness. */
    public Plan planForced(List<String> addresses) {
        return plan(addresses, System.currentTimeMillis(), true);
    }

    /**
     * Classifies each address: fresh/reused, queued, skipped (private or still inside its
     * failed/disputed window), deduplicated by normalised address.
     */
    public Plan plan(List<String> addresses, long now, boolean force) {
        Plan plan = new Plan(force);
        if (addresses == null) return plan;
        Set<String> seen = new LinkedHashSet<>();
        for (String raw : addresses) {
            if (raw == null || raw.trim().isEmpty()) continue;
            String key = IpRange.normalizeAddress(raw);
            if (key == null) {
                plan.skipped.add(raw.trim());
                continue;
            }
            if (!seen.add(key)) continue;
            plan.candidates.add(key);
            if (HttpGeoSource.isNonPublic(key)) {
                plan.privateAddresses.add(key);
                plan.skipped.add(key);
                continue;
            }
            CountryVerdict verdict = directory == null ? null : directory.get(key);
            if (force) {
                plan.queue.add(key);
                continue;
            }
            if (verdict == null) {
                plan.queue.add(key);
            } else if (CountryExpiry.shouldRefresh(verdict, now)) {
                plan.queue.add(key);
            } else if (verdict.displayable(now)) {
                plan.reused.add(key);
            } else {
                plan.skipped.add(key);
            }
        }
        return plan;
    }

    /**
     * Runs the plan on the calling thread. Every answer is merged through
     * {@link CountryStore#merge} so a failed refresh keeps the last known valid country
     * as STALE. Cancellation stops new lookups and keeps everything already recorded.
     */
    public Progress run(Plan plan, Listener listener, long now) {
        running = true;
        cancelled = false;
        int processed = 0;
        int known = 0;
        int unknown = 0;
        int failed = 0;
        int skipped = plan.skippedCount();
        int total = plan.total();
        Map<String, Boolean> notified = new LinkedHashMap<>();
        if (listener != null) {
            for (String address : plan.reused) {
                CountryVerdict verdict = directory == null ? null : directory.get(address);
                if (verdict == null) continue;
                notified.put(address, Boolean.TRUE);
                listener.onVerdict(address, verdict, true);
            }
            listener.onProgress(new Progress(0, total, 0, 0, 0, skipped,
                    plan.queued(), plan.reusedCount(), false));
        }
        for (String address : plan.queue) {
            if (cancelled) break;
            CountryVerdict detected = null;
            try {
                detected = lookup == null ? null : lookup.lookup(address);
            } catch (RuntimeException e) {
                LogBus.log("ERROR", "country monitor lookup failed for " + address + ": " + e);
            }
            if (detected == null) {
                detected = CountryVerdict.unknown(address, "no answer");
            }
            CountryVerdict previous = directory == null ? null : directory.get(address);
            CountryVerdict stored = CountryStore.merge(previous, detected, now);
            if (directory != null && stored != null) directory.put(stored);
            processed++;
            CountryVerdict.Status status = stored == null
                    ? CountryVerdict.Status.UNKNOWN : stored.statusAt(now);
            switch (status) {
                case FRESH:
                case STALE:
                    known++;
                    break;
                case FAILED:
                    failed++;
                    break;
                default:
                    unknown++;
                    break;
            }
            if (listener != null && stored != null) {
                notified.put(address, Boolean.TRUE);
                listener.onVerdict(address, stored, false);
                listener.onProgress(new Progress(processed, total, known, unknown, failed,
                        skipped, plan.queued() - processed, plan.reusedCount(), false));
            }
        }
        Progress done = new Progress(processed, total, known, unknown, failed, skipped,
                plan.queued() - processed, plan.reusedCount(), cancelled);
        running = false;
        LogBus.log(cancelled ? "WARN" : "INFO", "country monitor " + (cancelled ? "stopped" : "finished")
                + " · " + done.summary());
        if (listener != null) listener.onFinished(done, cancelled);
        return done;
    }

    public Progress run(Plan plan, Listener listener) {
        return run(plan, listener, System.currentTimeMillis());
    }
}
