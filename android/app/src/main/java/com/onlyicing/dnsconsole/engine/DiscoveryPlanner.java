package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Turns a {@link DiscoverySpec} into a bounded, deterministic list of resolver
 * candidates, and refines that list during an adaptive scan.
 *
 * <p>Adaptive behaviour is split in two pure steps so it can be tested without any
 * network: {@link #plan} builds the pool (manual entries, documented seeds, addresses
 * sampled from ranges), and {@link #refine} chooses the next batch from what has been
 * learned. Exploration is never dropped: a fixed share of every batch goes to the
 * least-tested countries, so a country that happened to answer slowly once cannot be
 * starved of candidates.</p>
 */
public final class DiscoveryPlanner {

    /** Fraction of each adaptive batch reserved for under-explored countries. */
    public static final double EXPLORATION_SHARE = 0.3;

    private DiscoveryPlanner() {}

    public static final class Candidate {
        public final Resolver resolver;
        /** Documented group ("DE", "GLOBAL") or null for an address from a range. */
        public final String countryHint;
        public final String origin;
        public final IpRange range;

        Candidate(Resolver resolver, String countryHint, String origin, IpRange range) {
            this.resolver = resolver;
            this.countryHint = countryHint;
            this.origin = origin;
            this.range = range;
        }

        public String key() {
            return resolver.key();
        }

        /** Country used for grouping before detection: hint, else detected value, else unknown. */
        public String group(CountryDirectory directory) {
            if (countryHint != null) return countryHint;
            CountryVerdict verdict = directory == null ? null : directory.get(resolver.address);
            if (verdict != null && verdict.known()) return verdict.countryCode;
            return resolver.countryCode == null ? "unknown" : resolver.countryCode;
        }
    }

    public static final class Plan {
        public final List<Candidate> candidates;
        public final List<String> notes;
        public final List<String> invalidRanges;
        public final int excluded;
        public final int duplicates;

        Plan(List<Candidate> candidates, List<String> notes, List<String> invalidRanges,
             int excluded, int duplicates) {
            this.candidates = Collections.unmodifiableList(candidates);
            this.notes = Collections.unmodifiableList(notes);
            this.invalidRanges = Collections.unmodifiableList(invalidRanges);
            this.excluded = excluded;
            this.duplicates = duplicates;
        }
    }

    public static Plan plan(DiscoverySpec spec, CountryDirectory directory) {
        List<Candidate> out = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        int excluded = 0;
        int duplicates = 0;
        DiscoverySpec.Exclusions exclusions = spec.exclusions();
        if (!exclusions.invalid.isEmpty()) {
            notes.add(exclusions.invalid.size() + " exclusion line(s) were not valid IPs/ranges");
        }

        // 1. Manual entries are always eligible; the user asked for them explicitly.
        for (Resolver resolver : spec.manual) {
            if (resolver == null || resolver.address == null || resolver.address.trim().isEmpty()) continue;
            String canonical = IpRange.normalizeAddress(resolver.address);
            String address = canonical == null ? resolver.address : canonical;
            if (exclusions.excludes(address)) {
                excluded++;
                continue;
            }
            String group = CountryDirectory.groupOf(resolver);
            if (!exclusions.countries.isEmpty() && exclusions.countries.contains(group)) {
                excluded++;
                continue;
            }
            if (!keys.add(address.toLowerCase(Locale.ROOT))) {
                duplicates++;
                continue;
            }
            Resolver copy = new Resolver(resolver.name, address, resolver.provider, resolver.system);
            if (resolver.countryCode != null) {
                copy.applyCountry(resolver.countryCode, resolver.countryName,
                        resolver.countryConfidence);
            } else if (directory != null) {
                directory.apply(copy);
            }
            out.add(new Candidate(copy, resolver.countryCode, "manual", null));
        }

        // 2. Documented seeds for the chosen groups.
        Set<String> groups = spec.countries;
        if (groups.isEmpty()) groups = new LinkedHashSet<>(CountryCatalog.groups());
        for (CountryCatalog.Seed seed : CountryCatalog.forGroups(groups)) {
            if (!spec.includeIpv6 && seed.address.indexOf(':') >= 0) continue;
            if (exclusions.excludes(seed.address)) {
                excluded++;
                continue;
            }
            if (exclusions.countries.contains(seed.group())) {
                excluded++;
                continue;
            }
            if (!keys.add(seed.address.toLowerCase(Locale.ROOT))) {
                duplicates++;
                continue;
            }
            out.add(new Candidate(seed.toResolver(), seed.group(), "seed", null));
        }

        // 3. Addresses sampled from the supplied ranges.
        DiscoverySpec.Ranges parsed = spec.ranges();
        for (IpRange range : parsed.ranges) {
            if (range.family == 6 && !spec.includeIpv6) {
                notes.add("IPv6 range skipped: IPv6 is disabled for this scan (" + range.describe() + ")");
                continue;
            }
            List<String> addresses = range.sample(spec.rangeCandidates, spec.seed + range.start.hashCode());
            int added = 0;
            for (String address : addresses) {
                if (exclusions.excludes(address)) {
                    excluded++;
                    continue;
                }
                if (!keys.add(address.toLowerCase(Locale.ROOT))) {
                    duplicates++;
                    continue;
                }
                Resolver resolver = new Resolver(address, address, "range", false);
                CountryVerdict known = directory == null ? null : directory.get(address);
                String hint = known == null ? null
                        : known.displayCode(System.currentTimeMillis());
                if (hint != null) resolver.applyCountryState(hint, known.countryName,
                        known.confidence.label(), known.statusAt(System.currentTimeMillis()).name(),
                        known.region);
                out.add(new Candidate(resolver, hint, "range", range));
                added++;
            }
            if (added == 0) {
                notes.add("range produced no new candidates: " + range.describe());
            }
        }
        if (!parsed.invalid.isEmpty()) {
            notes.add(parsed.invalid.size() + " range line(s) could not be parsed");
        }
        if (out.isEmpty()) notes.add("the plan is empty: add a range, choose a country or import a list");

        List<Candidate> ordered = order(spec, out, directory, notes);
        return new Plan(ordered, notes, parsed.invalid, excluded, duplicates);
    }

    /** Applies the discovery mode, per-country caps and the total cap. */
    private static List<Candidate> order(DiscoverySpec spec, List<Candidate> pool,
                                         CountryDirectory directory, List<String> notes) {
        List<Candidate> result = new ArrayList<>();
        if (pool.isEmpty()) return result;
        Map<String, List<Candidate>> byGroup = new LinkedHashMap<>();
        for (Candidate candidate : pool) {
            String group = candidate.group(directory);
            if (!spec.countries.isEmpty() && !spec.countries.contains(group)
                    && candidate.range == null && !"manual".equals(candidate.origin)) {
                // Documented seeds outside the choice are out; a manual entry and a range
                // address (country unknown until detected) stay eligible.
                continue;
            }
            List<Candidate> list = byGroup.get(group);
            if (list == null) {
                list = new ArrayList<>();
                byGroup.put(group, list);
            }
            list.add(candidate);
        }

        switch (spec.mode) {
            case RANDOM: {
                List<Candidate> shuffled = new ArrayList<>(pool);
                Collections.shuffle(shuffled, new java.util.Random(spec.seed));
                result.addAll(shuffled);
                break;
            }
            case BALANCED: {
                Map<String, Integer> taken = new LinkedHashMap<>();
                boolean progress = true;
                while (result.size() < spec.maxResolvers && progress) {
                    progress = false;
                    for (List<Candidate> list : byGroup.values()) {
                        if (result.size() >= spec.maxResolvers) break;
                        String group = list.isEmpty() ? "" : list.get(0).group(directory);
                        int count = taken.getOrDefault(group, 0);
                        if (count >= spec.perCountry || list.isEmpty()) continue;
                        result.add(list.remove(0));
                        taken.put(group, count + 1);
                        progress = true;
                    }
                }
                break;
            }
            case ADAPTIVE: {
                int groupCount = Math.max(1, byGroup.size());
                int initial = Math.max(1, Math.min(spec.perCountry,
                        (int) Math.ceil((double) spec.maxResolvers / (groupCount * 2.0))));
                Map<String, Integer> taken = new LinkedHashMap<>();
                for (Map.Entry<String, List<Candidate>> entry : byGroup.entrySet()) {
                    List<Candidate> list = entry.getValue();
                    for (int i = 0; i < initial && i < list.size(); i++) {
                        result.add(list.get(i));
                        taken.put(entry.getKey(), i + 1);
                    }
                }
                // Remaining candidates stay in the pool for refine(); the cap is the plan cap.
                for (Map.Entry<String, List<Candidate>> entry : byGroup.entrySet()) {
                    int already = taken.getOrDefault(entry.getKey(), 0);
                    List<Candidate> list = entry.getValue();
                    for (int i = already; i < list.size() && result.size() < spec.maxResolvers; i++) {
                        if (i - already >= spec.perCountry - already) break;
                        result.add(list.get(i));
                    }
                }
                notes.add("adaptive: " + result.size() + " candidates in the pool, "
                        + initial + " per country screened first");
                break;
            }
            case SELECTED_ONLY: {
                for (Map.Entry<String, List<Candidate>> entry : byGroup.entrySet()) {
                    int count = 0;
                    for (Candidate candidate : entry.getValue()) {
                        if (count >= spec.perCountry) break;
                        result.add(candidate);
                        count++;
                    }
                }
                notes.add("selected-only: " + (spec.countries.isEmpty()
                        ? "no country chosen, so every documented group is included"
                        : "probing only the chosen countries (range addresses are kept and "
                        + "filtered after detection)"));
                break;
            }
            default: { // COUNTRY_FIRST
                for (Map.Entry<String, List<Candidate>> entry : byGroup.entrySet()) {
                    int count = 0;
                    for (Candidate candidate : entry.getValue()) {
                        if (count >= spec.perCountry) break;
                        result.add(candidate);
                        count++;
                    }
                }
                notes.add("country first: grouped in seed order, " + spec.perCountry
                        + " per country");
                break;
            }
        }

        List<Candidate> capped = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Map<String, Integer> perGroup = new LinkedHashMap<>();
        for (Candidate candidate : result) {
            if (capped.size() >= spec.maxResolvers) break;
            String group = candidate.group(directory);
            int count = perGroup.getOrDefault(group, 0);
            if (count >= spec.perCountry && spec.mode != DiscoverySpec.Mode.RANDOM) continue;
            if (!seen.add(candidate.key())) continue;
            capped.add(candidate);
            perGroup.put(group, count + 1);
        }
        return capped;
    }

    /** Per-country observations gathered while screening. */
    public static final class CountryStat {
        public final String country;
        public int tested;
        public int answered;
        public int failed;
        public double bestMedian = Double.MAX_VALUE;

        public CountryStat(String country) {
            this.country = country;
        }

        public void record(boolean ok, double medianMs) {
            tested++;
            if (ok) {
                answered++;
                if (medianMs > 0 && medianMs < bestMedian) bestMedian = medianMs;
            } else {
                failed++;
            }
        }

        /**
         * Answer rate weighted by speed. Countries with no observations score 0.5 so they
         * keep receiving exploration slots instead of being panned.
         */
        public double score() {
            if (tested == 0) return 0.5;
            double rate = (double) answered / (double) tested;
            double speed = bestMedian == Double.MAX_VALUE ? 0.25
                    : 1.0 / (1.0 + Math.max(0, bestMedian) / 60.0);
            return rate * (0.4 + 0.6 * speed);
        }
    }

    /**
     * Chooses the next adaptive batch.
     *
     * @param pool      every candidate in the plan (explored and not yet explored)
     * @param explored  keys already probed
     * @param stats     per-country observations; missing countries are treated as untested
     * @param batchSize how many candidates to return
     */
    public static List<Candidate> refine(DiscoverySpec spec, List<Candidate> pool,
                                         Set<String> explored, Map<String, CountryStat> stats,
                                         int batchSize) {
        List<Candidate> out = new ArrayList<>();
        if (pool == null || pool.isEmpty() || batchSize <= 0) return out;
        Set<String> taken = new HashSet<>();
        Map<String, List<Candidate>> unexplored = new LinkedHashMap<>();
        for (Candidate candidate : pool) {
            if (explored != null && explored.contains(candidate.key())) continue;
            String group = candidate.countryHint == null ? "unknown" : candidate.countryHint;
            List<Candidate> list = unexplored.get(group);
            if (list == null) {
                list = new ArrayList<>();
                unexplored.put(group, list);
            }
            list.add(candidate);
        }
        if (unexplored.isEmpty()) return out;

        // Exploration: the least-tested countries first, round-robin, never skipped entirely.
        int exploration = Math.max(1, (int) Math.ceil(batchSize * EXPLORATION_SHARE));
        List<String> byTested = new ArrayList<>(unexplored.keySet());
        Collections.sort(byTested, (a, b) -> {
            int ta = stats == null || !stats.containsKey(a) ? 0 : stats.get(a).tested;
            int tb = stats == null || !stats.containsKey(b) ? 0 : stats.get(b).tested;
            if (ta != tb) return ta - tb;
            return a.compareTo(b);
        });
        int cursor = 0;
        while (out.size() < exploration && cursor < byTested.size() * batchSize) {
            String group = byTested.get(cursor % byTested.size());
            List<Candidate> list = unexplored.get(group);
            if (list != null && !list.isEmpty()) {
                Candidate candidate = list.remove(0);
                if (taken.add(candidate.key())) out.add(candidate);
            }
            cursor++;
            boolean any = false;
            for (List<Candidate> remaining : unexplored.values()) {
                if (!remaining.isEmpty()) {
                    any = true;
                    break;
                }
            }
            if (!any) break;
        }

        // Exploitation: best-measured countries first.
        List<String> byScore = new ArrayList<>(unexplored.keySet());
        Collections.sort(byScore, (a, b) -> {
            double sa = stats == null || !stats.containsKey(a) ? 0.5 : stats.get(a).score();
            double sb = stats == null || !stats.containsKey(b) ? 0.5 : stats.get(b).score();
            if (Math.abs(sa - sb) > 1e-9) return Double.compare(sb, sa);
            return a.compareTo(b);
        });
        for (String group : byScore) {
            List<Candidate> list = unexplored.get(group);
            if (list == null) continue;
            while (!list.isEmpty() && out.size() < batchSize) {
                Candidate candidate = list.remove(0);
                if (taken.add(candidate.key())) out.add(candidate);
            }
            if (out.size() >= batchSize) break;
        }
        return out;
    }

    /** Small helper for callers that only have resolver rows. */
    public static Set<String> keysOf(List<Candidate> candidates) {
        Set<String> out = new LinkedHashSet<>();
        for (Candidate candidate : candidates) out.add(candidate.key());
        return out;
    }

}
