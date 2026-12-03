package com.onlyicing.dnsconsole.engine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The durable country database: the single writer of persisted country records.
 *
 * <p>Storage is bounded twice over — {@link #MAX_RECORDS} records and
 * {@link #MAX_BYTES} bytes of serialized JSON, whichever is reached first — and pruned
 * before every write. Eviction keeps the useful records: addresses in the current
 * resolver list are never dropped, fresh records outlive stale ones, and a stale record
 * that still holds a last-known-valid country outlives a record that holds none.</p>
 *
 * <p>Writes are staged: {@link #stage} records a verdict in memory and flushes every
 * {@link #WRITE_BATCH} verdicts, {@link #record} writes immediately (the discovery path's
 * single-verdict case), and {@link #flush} is called when a batch finishes or the app
 * pauses. A failed refresh never deletes a known country: {@link #merge} turns it into a
 * STALE record that keeps code, name and evidence.</p>
 */
public final class CountryStore {

    public static final int MAX_RECORDS = 2000;
    public static final int MAX_BYTES = 512 * 1024;
    public static final int SCHEMA = 2;
    public static final int WRITE_BATCH = 8;

    /** The preference key the 2.3.1 verdict array lived in; stays readable. */
    public static final String KEY = "countries";
    /** One-time copy of the v1 payload, written only when it does not already exist. */
    public static final String BACKUP_KEY = "countries_backup_v1";

    /** Where the serialized payload goes — a SharedPreferences-backed sink in the app. */
    public interface Sink {
        String read(String key);

        void write(String key, String value);
    }

    private final CountryDirectory directory = new CountryDirectory();
    private final Sink sink;
    private final Set<String> protectedAddresses = new LinkedHashSet<>();
    private int pending;
    private long lastLoadNow = System.currentTimeMillis();

    public CountryStore(Sink sink) {
        this.sink = sink;
    }

    public CountryDirectory directory() {
        return directory;
    }

    /** Reads the stored payload, migrating the 2.3.1 array when that is what it finds. */
    public synchronized void load() {
        load(System.currentTimeMillis());
    }

    public synchronized void load(long now) {
        lastLoadNow = now;
        if (sink == null) return;
        String raw = sink.read(KEY);
        if (raw == null || raw.trim().isEmpty()) return;
        if (raw.trim().startsWith("[")) {
            String migrated = migrateV1(raw, now);
            if (migrated == null) {
                // A corrupt v1 payload is left untouched so it can be inspected or
                // re-imported later; the in-memory store simply starts empty.
                directory.clear();
                LogBus.log("WARN", "country store v1 payload is not readable; key left intact");
                return;
            }
            if (sink.read(BACKUP_KEY) == null) sink.write(BACKUP_KEY, raw);
            directory.load(migrated);
            prune(now);
            flush();
            LogBus.log("INFO", "country store migrated from schema 1 · "
                    + directory.size() + " records");
            return;
        }
        try {
            JSONObject root = new JSONObject(raw);
            int schema = root.optInt("schema", 1);
            JSONArray records = root.optJSONArray("records");
            if (records == null) return;
            directory.load(records.toString());
            if (schema != SCHEMA) {
                prune(now);
                flush();
            }
        } catch (Exception e) {
            // A corrupt payload reads as an empty store; the v1 backup stays intact.
            directory.clear();
            LogBus.log("WARN", "country store could not be read: " + e.getClass().getSimpleName());
        }
    }

    /**
     * Maps a 2.3.1 verdict array to schema 2: codes and names survive, every status is
     * derived from the stored evidence and timestamp, missing fields are not invented.
     */
    public static String migrateV1(String raw, long now) {
        JSONArray out = new JSONArray();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                CountryVerdict verdict = CountryVerdict.fromJson(array.optJSONObject(i));
                if (verdict == null) continue;
                CountryVerdict.Status status = CountryExpiry.deriveStatus(verdict, now);
                JSONObject object = verdict.toJson();
                object.put("status", status.name());
                out.put(object);
            }
        } catch (Exception e) {
            return null;
        }
        return out.toString();
    }

    /** Adds a verdict and writes immediately (used by the single-verdict discovery path). */
    public synchronized CountryVerdict record(CountryVerdict verdict) {
        CountryVerdict stored = apply(verdict, System.currentTimeMillis());
        flush();
        return stored;
    }

    public synchronized CountryVerdict record(CountryVerdict verdict, long now) {
        CountryVerdict stored = apply(verdict, now);
        flush();
        return stored;
    }

    /** Adds a verdict in memory and writes every {@link #WRITE_BATCH} verdicts. */
    public synchronized CountryVerdict stage(CountryVerdict verdict) {
        return stage(verdict, System.currentTimeMillis());
    }

    public synchronized CountryVerdict stage(CountryVerdict verdict, long now) {
        CountryVerdict stored = apply(verdict, now);
        if (++pending >= WRITE_BATCH) flush();
        return stored;
    }

    /** Persists what is in memory; safe to call often. */
    public synchronized void flush() {
        pending = 0;
        if (sink == null) return;
        prune(System.currentTimeMillis());
        sink.write(KEY, toJson());
    }

    public synchronized void flush(long now) {
        pending = 0;
        if (sink == null) return;
        prune(now);
        sink.write(KEY, toJson());
    }

    /**
     * Merges a new detection into the record it replaces.
     *
     * <p>A usable answer wins. A failure or an unresolved disagreement over a previously
     * valid record keeps the country and flips the record to STALE (or DISPUTED) instead
     * of erasing it.</p>
     */
    public static CountryVerdict merge(CountryVerdict previous, CountryVerdict incoming, long now) {
        if (incoming == null) return previous;
        if (previous == null || previous.countryCode == null) return incoming;
        boolean stillConflicting = incoming.consistency
                == CountryVerdict.Consistency.DISAGREEMENT;
        // A single-source answer is not the verification a dispute needs (decision 4).
        boolean notVerified = incoming.confidence == CountryVerdict.Confidence.LOW;
        if (previous.statusAt(now) == CountryVerdict.Status.DISPUTED
                && (stillConflicting || notVerified)) {
            return disputed(previous, incoming);
        }
        if (incoming.countryCode != null && !stillConflicting) {
            return incoming;
        }
        if (stillConflicting) return disputed(previous, incoming);
        return previous.asStale(now, incoming.failureDetail());
    }

    private static CountryVerdict disputed(CountryVerdict previous, CountryVerdict incoming) {
        return new CountryVerdict(previous.address, previous.countryCode,
                previous.countryName, previous.consistency, previous.confidence,
                previous.sourcesAnswered, previous.sourcesConflicting, previous.attempts,
                previous.repeats, previous.detectedAt, previous.truncated, previous.region,
                CountryVerdict.Status.DISPUTED,
                incoming.failureDetail().isEmpty() ? "sources disagree"
                        : "sources disagree: " + incoming.failureDetail());
    }

    /** Records in the store, oldest first by last check. */
    public synchronized List<CountryVerdict> records() {
        List<CountryVerdict> out = new ArrayList<>(directory.records());
        Collections.sort(out, new Comparator<CountryVerdict>() {
            @Override
            public int compare(CountryVerdict a, CountryVerdict b) {
                return Long.compare(a.detectedAt, b.detectedAt);
            }
        });
        return out;
    }

    public synchronized int size() {
        return directory.size();
    }

    public synchronized CountryVerdict get(String address) {
        return directory.get(address);
    }

    public synchronized long serializedBytes() {
        return toJson().getBytes(StandardCharsets.UTF_8).length;
    }

    /** Addresses that must survive pruning: the resolvers currently in the app's list. */
    public synchronized void setProtectedAddresses(Set<String> addresses) {
        protectedAddresses.clear();
        if (addresses == null) return;
        for (String address : addresses) {
            String key = IpRange.normalizeAddress(address);
            protectedAddresses.add(key == null ? String.valueOf(address) : key);
        }
    }

    public synchronized String toJson() {
        JSONObject root = new JSONObject();
        try {
            root.put("schema", SCHEMA);
            JSONArray records = new JSONArray();
            for (CountryVerdict verdict : directory.records()) records.put(verdict.toJson());
            root.put("records", records);
        } catch (Exception ignored) {
            // primitives only
        }
        return root.toString();
    }

    private CountryVerdict apply(CountryVerdict verdict, long now) {
        if (verdict == null) return null;
        CountryVerdict previous = directory.get(verdict.address);
        CountryVerdict stored = merge(previous, verdict, now);
        if (stored != null) directory.put(stored);
        return stored;
    }

    /**
     * Enforces both caps before a write. Eviction order: unprotected records first, then
     * records with no country before ones that hold a last-known value, then stale before
     * fresh, then oldest check first.
     */
    synchronized void prune(long now) {
        List<CountryVerdict> all = directory.records();
        if (all.size() > MAX_RECORDS) {
            List<CountryVerdict> evictable = evictionOrder(all, now);
            int excess = all.size() - MAX_RECORDS;
            for (int i = 0; i < excess && i < evictable.size(); i++) {
                directory.remove(evictable.get(i).address);
            }
        }
        while (serializedBytes() > MAX_BYTES) {
            List<CountryVerdict> evictable = evictionOrder(directory.records(), now);
            if (evictable.isEmpty()) break;
            int batch = 0;
            while (batch < WRITE_BATCH && batch < evictable.size()
                    && serializedBytes() > MAX_BYTES) {
                directory.remove(evictable.get(batch).address);
                batch++;
            }
        }
    }

    private List<CountryVerdict> evictionOrder(List<CountryVerdict> all, final long now) {
        List<CountryVerdict> out = new ArrayList<>();
        for (CountryVerdict verdict : all) {
            if (verdict.address != null && protectedAddresses.contains(verdict.address)) continue;
            out.add(verdict);
        }
        Collections.sort(out, new Comparator<CountryVerdict>() {
            @Override
            public int compare(CountryVerdict a, CountryVerdict b) {
                int c = Integer.compare(holdsCountry(a) ? 1 : 0, holdsCountry(b) ? 1 : 0);
                if (c != 0) return c;
                c = Integer.compare(fresh(a) ? 1 : 0, fresh(b) ? 1 : 0);
                if (c != 0) return c;
                return Long.compare(a.detectedAt, b.detectedAt);
            }

            private boolean holdsCountry(CountryVerdict verdict) {
                return verdict.countryCode != null;
            }

            private boolean fresh(CountryVerdict verdict) {
                return verdict.statusAt(now) == CountryVerdict.Status.FRESH;
            }
        });
        return out;
    }
}
