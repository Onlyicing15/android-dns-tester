package com.onlyicing.dnsconsole.engine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Persistable index of country verdicts, keyed by canonical resolver address. */
public final class CountryDirectory {

    private final Map<String, CountryVerdict> verdicts = new LinkedHashMap<>();

    public synchronized void put(CountryVerdict verdict) {
        if (verdict == null || verdict.address == null || verdict.address.isEmpty()) return;
        String key = IpRange.normalizeAddress(verdict.address);
        verdicts.put(key == null ? verdict.address.toLowerCase(Locale.ROOT) : key, verdict);
    }

    public synchronized CountryVerdict get(String address) {
        String key = IpRange.normalizeAddress(address);
        return verdicts.get(key == null ? String.valueOf(address).toLowerCase(Locale.ROOT) : key);
    }

    public synchronized boolean has(String address) {
        return get(address) != null;
    }

    /** Applies the recorded verdict (if any) to a resolver and returns it. */
    public synchronized Resolver apply(Resolver resolver) {
        return apply(resolver, System.currentTimeMillis());
    }

    /**
     * Applies a stored verdict at {@code now}: a fresh or stale record keeps its flag and
     * code (stale is labelled), while disputed/failed/unknown/private records clear the
     * code so no flag can be borrowed from a country the data no longer supports.
     */
    public synchronized Resolver apply(Resolver resolver, long now) {
        if (resolver == null) return null;
        applyTo(resolver, get(resolver.address), now);
        return resolver;
    }

    /**
     * Applies one verdict with its state: only FRESH/STALE carry a code, so no caller can
     * accidentally display a disputed, failed, unknown or private record as a country.
     */
    public static void applyTo(Resolver resolver, CountryVerdict verdict, long now) {
        if (resolver == null || verdict == null) return;
        CountryVerdict.Status status = verdict.statusAt(now);
        resolver.applyCountryState(verdict.displayCode(now), verdict.countryName,
                verdict.confidence.label(), status.name(), verdict.region);
        resolver.countryCheckedAt = verdict.detectedAt;
    }

    public synchronized List<Resolver> applyAll(List<Resolver> resolvers) {
        List<Resolver> out = new ArrayList<>();
        for (Resolver resolver : resolvers) out.add(apply(resolver));
        return out;
    }

    /** Every record currently held, in insertion order. */
    public synchronized List<CountryVerdict> records() {
        return new ArrayList<>(verdicts.values());
    }

    public synchronized void remove(String address) {
        String key = IpRange.normalizeAddress(address);
        verdicts.remove(key == null ? String.valueOf(address).toLowerCase(Locale.ROOT) : key);
    }

    public synchronized int size() {
        return verdicts.size();
    }

    public synchronized void clear() {
        verdicts.clear();
    }

    /**
     * Group key for a resolver: detected country, documented country, or "unknown".
     * Disputed, failed, unknown and private addresses all group under "unknown" — never
     * under a country that the data does not support.
     */
    public static String groupOf(Resolver resolver) {
        if (resolver == null) return "unknown";
        if (resolver.countryCode != null && !resolver.countryCode.trim().isEmpty()
                && !Resolver.STATUS_DISPUTED.equals(resolver.countryStatus)
                && !Resolver.STATUS_FAILED.equals(resolver.countryStatus)) {
            return resolver.countryCode.toUpperCase(Locale.ROOT);
        }
        return "unknown";
    }

    public static String labelOf(Resolver resolver) {
        if (resolver == null) return "unknown";
        if (resolver.countryCode != null && !resolver.countryCode.trim().isEmpty()) {
            String name = resolver.countryName == null
                    ? CountryCatalog.countryName(resolver.countryCode) : resolver.countryName;
            String confidence = resolver.countryConfidence == null || resolver.countryConfidence.isEmpty()
                    ? "" : " · " + resolver.countryConfidence;
            return resolver.countryCode.toUpperCase(Locale.ROOT) + confidence;
        }
        return "unknown";
    }

    /** Keeps resolvers whose detected/documented country is in the chosen set. */
    public static List<Resolver> filterCountries(List<Resolver> resolvers, Set<String> countries) {
        if (countries == null || countries.isEmpty()) return new ArrayList<>(resolvers);
        List<Resolver> out = new ArrayList<>();
        for (Resolver resolver : resolvers) {
            String group = groupOf(resolver);
            if (countries.contains(group)) out.add(resolver);
        }
        return out;
    }

    /** Counts resolvers per country group, sorted by count then code. */
    public static Map<String, Integer> counts(List<Resolver> resolvers) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Resolver resolver : resolvers) {
            String group = groupOf(resolver);
            Integer current = out.get(group);
            out.put(group, current == null ? 1 : current + 1);
        }
        return out;
    }

    /** Country groups present in a resolver list, with "unknown" last. */
    public static List<String> groupsIn(List<Resolver> resolvers) {
        Set<String> groups = new LinkedHashSet<>(counts(resolvers).keySet());
        List<String> out = new ArrayList<>(groups);
        Collections.sort(out, (a, b) -> {
            if ("unknown".equals(a)) return 1;
            if ("unknown".equals(b)) return -1;
            return a.compareToIgnoreCase(b);
        });
        return out;
    }

    public synchronized String toJson() {
        JSONArray array = new JSONArray();
        for (CountryVerdict verdict : verdicts.values()) array.put(verdict.toJson());
        return array.toString();
    }

    public synchronized void load(String json) {
        verdicts.clear();
        if (json == null || json.trim().isEmpty()) return;
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                CountryVerdict verdict = CountryVerdict.fromJson(array.optJSONObject(i));
                if (verdict != null) put(verdict);
            }
        } catch (Exception ignored) {
            // A corrupt cache reads as empty; it is re-detected on demand.
        }
    }
}
