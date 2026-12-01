package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Country detection with three repeats per resolver across independent sources.
 *
 * <p>The result records every single lookup, so the UI can show exactly what happened
 * instead of a single confident-looking flag. Consistency is derived from the raw
 * answers: unanimous, majority, disagreement or unavailable, and confidence is capped
 * by how much independent evidence exists. A resolver is never labelled with a
 * country when no source answered.</p>
 */
public final class CountryDetector {

    public static final int DEFAULT_REPEATS = 3;

    /** Injected so unit tests never sleep. */
    public interface Sleeper {
        void sleep(long ms);
    }

    private final List<GeoSource> sources;
    private final int repeats;
    private final long pauseMs;
    private final Sleeper sleeper;

    public CountryDetector() {
        this(HttpGeoSource.defaults(), DEFAULT_REPEATS, 150, new Sleeper() {
            @Override
            public void sleep(long ms) {
                try {
                    Thread.sleep(ms);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
    }

    public CountryDetector(List<GeoSource> sources, int repeats, long pauseMs, Sleeper sleeper) {
        this.sources = new ArrayList<>(sources);
        this.repeats = Math.max(1, repeats);
        this.pauseMs = Math.max(0, pauseMs);
        this.sleeper = sleeper == null ? new Sleeper() {
            @Override
            public void sleep(long ms) {
            }
        } : sleeper;
    }

    public int repeats() {
        return repeats;
    }

    public List<String> sourceIds() {
        List<String> out = new ArrayList<>();
        for (GeoSource source : sources) out.add(source.id());
        return out;
    }

    public CountryVerdict detect(Resolver resolver) {
        return resolver == null ? CountryVerdict.unknown("", "no resolver")
                : detectAddress(resolver.address);
    }

    public CountryVerdict detectAddress(String rawAddress) {
        String address = IpRange.normalizeAddress(rawAddress);
        if (address == null) {
            return CountryVerdict.unknown(rawAddress == null ? "" : rawAddress,
                    "not an IPv4/IPv6 literal");
        }
        List<CountryVerdict.Attempt> attempts = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        Set<String> answeredSources = new LinkedHashSet<>();
        int answered = 0;
        for (int repeat = 0; repeat < repeats; repeat++) {
            for (GeoSource source : sources) {
                GeoSource.GeoAnswer answer;
                try {
                    answer = source.lookup(address);
                } catch (Throwable t) {
                    answer = GeoSource.GeoAnswer.unavailable(source.id(),
                            t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
                }
                if (answer == null) {
                    answer = GeoSource.GeoAnswer.unavailable(source.id(), "no answer");
                }
                attempts.add(new CountryVerdict.Attempt(repeat, source.id(),
                        answer.countryCode, answer.ok, answer.detail));
                if (answer.ok && answer.countryCode != null) {
                    answered++;
                    answeredSources.add(source.id());
                    Integer current = counts.get(answer.countryCode);
                    counts.put(answer.countryCode, current == null ? 1 : current + 1);
                }
            }
            if (repeat + 1 < repeats && pauseMs > 0) sleeper.sleep(pauseMs);
        }

        if (answered == 0) {
            return new CountryVerdict(address, null, null,
                    CountryVerdict.Consistency.UNAVAILABLE,
                    CountryVerdict.Confidence.UNKNOWN,
                    new ArrayList<String>(), new ArrayList<String>(), attempts, repeats,
                    System.currentTimeMillis());
        }

        String best = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > bestCount) {
                best = entry.getKey();
                bestCount = entry.getValue();
            }
        }
        Set<String> conflicting = new LinkedHashSet<>();
        for (String code : counts.keySet()) {
            if (!code.equals(best)) conflicting.add(code);
        }
        List<String> conflictingSources = new ArrayList<>();
        for (CountryVerdict.Attempt attempt : attempts) {
            if (attempt.ok && attempt.countryCode != null && !attempt.countryCode.equals(best)) {
                if (!conflictingSources.contains(attempt.source)) conflictingSources.add(attempt.source);
            }
        }

        CountryVerdict.Consistency consistency;
        CountryVerdict.Confidence confidence;
        if (counts.size() == 1) {
            consistency = answered >= 2
                    ? CountryVerdict.Consistency.UNANIMOUS
                    : CountryVerdict.Consistency.UNAVAILABLE;
            if (answered >= 3 && answeredSources.size() >= 2) {
                confidence = CountryVerdict.Confidence.HIGH;
            } else if (answered >= 2) {
                confidence = CountryVerdict.Confidence.MEDIUM;
            } else {
                confidence = CountryVerdict.Confidence.LOW;
            }
        } else {
            double ratio = (double) bestCount / (double) answered;
            if (ratio >= 0.75) {
                consistency = CountryVerdict.Consistency.MAJORITY;
                confidence = CountryVerdict.Confidence.MEDIUM;
            } else {
                consistency = CountryVerdict.Consistency.DISAGREEMENT;
                confidence = CountryVerdict.Confidence.LOW;
            }
        }
        return new CountryVerdict(address, best, CountryCatalog.countryName(best), consistency,
                confidence, new ArrayList<>(answeredSources), conflictingSources, attempts,
                repeats, System.currentTimeMillis());
    }
}
