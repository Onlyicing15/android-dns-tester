package com.onlyicing.dnsconsole.engine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Everything a DNS discovery scan needs: which countries, which address ranges, what to
 * exclude, how far to go, and whether countries are detected while scanning.
 *
 * <p>Bounds are clamped so a pasted {@code 0.0.0.0/0} cannot turn into a multi-hour scan:
 * a range contributes at most {@link #rangeCandidates} sampled addresses, and the whole
 * plan is capped by {@link #maxResolvers}.</p>
 */
public final class DiscoverySpec {

    public enum Mode {
        COUNTRY_FIRST, SELECTED_ONLY, RANDOM, BALANCED, ADAPTIVE;

        public String label() {
            switch (this) {
                case COUNTRY_FIRST: return "Country first";
                case SELECTED_ONLY: return "Selected only";
                case RANDOM: return "Random";
                case BALANCED: return "Balanced";
                default: return "Adaptive";
            }
        }

        public String description() {
            switch (this) {
                case COUNTRY_FIRST:
                    return "Seeds of the chosen countries first, one country at a time.";
                case SELECTED_ONLY:
                    return "Only the chosen countries; nothing else is probed.";
                case RANDOM:
                    return "Deterministic shuffle of the pool; needs ranges to find unlisted servers.";
                case BALANCED:
                    return "Round-robin across countries so no single country dominates.";
                default:
                    return "Screens a small sample per country, then spends the budget on the "
                            + "countries that answered fastest while still exploring the rest.";
            }
        }
    }

    public static final int DEFAULT_MAX_RESOLVERS = 120;
    public static final int DEFAULT_PER_COUNTRY = 10;
    public static final int DEFAULT_RANGE_CANDIDATES = 30;
    public static final int DEFAULT_SCREEN_SAMPLES = 2;
    public static final int DEFAULT_DEEP_SAMPLES = 6;

    public final Mode mode;
    public final Set<String> countries;
    public final String rangesText;
    public final String exclusionsText;
    public final List<Resolver> manual;
    public final int maxResolvers;
    public final int perCountry;
    public final int rangeCandidates;
    public final int screenSamples;
    public final int deepSamples;
    public final boolean includeIpv6;
    public final boolean detectCountries;
    public final boolean resume;
    public final long seed;

    private DiscoverySpec(Builder builder) {
        this.mode = builder.mode;
        this.countries = new LinkedHashSet<>(builder.countries);
        this.rangesText = builder.rangesText == null ? "" : builder.rangesText;
        this.exclusionsText = builder.exclusionsText == null ? "" : builder.exclusionsText;
        this.manual = new ArrayList<>(builder.manual);
        this.maxResolvers = clamp(builder.maxResolvers, 1, 2000);
        this.perCountry = clamp(builder.perCountry, 1, 500);
        this.rangeCandidates = clamp(builder.rangeCandidates, 1, 500);
        this.screenSamples = clamp(builder.screenSamples, 1, 5);
        this.deepSamples = clamp(builder.deepSamples, 3, 30);
        this.includeIpv6 = builder.includeIpv6;
        this.detectCountries = builder.detectCountries;
        this.resume = builder.resume;
        this.seed = builder.seed;
    }

    private static int clamp(int value, int lo, int hi) {
        return Math.max(lo, Math.min(hi, value));
    }

    public static Builder builder() {
        return new Builder();
    }

    public static DiscoverySpec defaults() {
        return builder().build();
    }

    /** Parsed ranges; invalid lines are returned in {@link Ranges#invalid}. */
    public Ranges ranges() {
        Ranges out = new Ranges();
        if (rangesText == null) return out;
        for (String line : rangesText.split("\\r?\\n")) {
            String value = line.trim();
            if (value.isEmpty() || value.startsWith("#") || value.startsWith("//")) continue;
            IpRange range = IpRange.parse(value);
            if (range == null) out.invalid.add(value);
            else out.ranges.add(range);
        }
        return out;
    }

    /** Parsed exclusions: addresses, CIDR/start-end ranges and {@code country:XX} entries. */
    public Exclusions exclusions() {
        Exclusions out = new Exclusions();
        if (exclusionsText == null) return out;
        for (String line : exclusionsText.split("[,\\r?\\n]")) {
            String value = line.trim();
            if (value.isEmpty() || value.startsWith("#") || value.startsWith("//")) continue;
            if (value.toLowerCase(Locale.ROOT).startsWith("country:")) {
                String code = value.substring("country:".length()).trim().toUpperCase(Locale.ROOT);
                if (!code.isEmpty()) out.countries.add(code);
                else out.invalid.add(value);
                continue;
            }
            IpRange range = IpRange.parse(value);
            if (range == null) out.invalid.add(value);
            else out.ranges.add(range);
        }
        return out;
    }

    public static final class Ranges {
        public final List<IpRange> ranges = new ArrayList<>();
        public final List<String> invalid = new ArrayList<>();
    }

    public static final class Exclusions {
        public final List<IpRange> ranges = new ArrayList<>();
        public final Set<String> countries = new LinkedHashSet<>();
        public final List<String> invalid = new ArrayList<>();

        public boolean excludes(String address) {
            for (IpRange range : ranges) {
                if (range.contains(address)) return true;
            }
            return false;
        }
    }

    public String signature(String targetKey) {
        StringBuilder sb = new StringBuilder();
        sb.append(mode.name()).append('|').append(targetKey).append('|')
                .append(sortedCountries()).append('|').append(seed).append('|')
                .append(maxResolvers).append('|').append(perCountry).append('|')
                .append(rangeCandidates).append('|').append(screenSamples).append('|')
                .append(deepSamples).append('|').append(includeIpv6).append('|')
                .append(rangesText.trim()).append('|').append(exclusionsText.trim());
        return Integer.toHexString(sb.toString().hashCode()) + "-" + sb.length();
    }

    private String sortedCountries() {
        List<String> list = new ArrayList<>(countries);
        java.util.Collections.sort(list);
        StringBuilder sb = new StringBuilder();
        for (String value : list) sb.append(value).append(',');
        return sb.toString();
    }

    public String describe() {
        Ranges ranges = ranges();
        String rangePart = ranges.ranges.isEmpty() ? "no ranges"
                : ranges.ranges.size() + " range" + (ranges.ranges.size() == 1 ? "" : "s");
        String countryPart = countries.isEmpty() ? "all countries"
                : countries.size() + " countr" + (countries.size() == 1 ? "y" : "ies");
        return mode.label() + " · " + countryPart + " · " + rangePart + " · max "
                + maxResolvers + " · " + perCountry + "/country";
    }

    public JSONObject toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put("mode", mode.name());
            JSONArray groups = new JSONArray();
            for (String code : countries) groups.put(code);
            object.put("countries", groups);
            object.put("ranges", rangesText);
            object.put("exclusions", exclusionsText);
            object.put("max", maxResolvers);
            object.put("perCountry", perCountry);
            object.put("rangeCandidates", rangeCandidates);
            object.put("screenSamples", screenSamples);
            object.put("deepSamples", deepSamples);
            object.put("ipv6", includeIpv6);
            object.put("detect", detectCountries);
            object.put("resume", resume);
            object.put("seed", seed);
            JSONArray manualArray = new JSONArray();
            for (Resolver resolver : manual) {
                JSONObject item = new JSONObject();
                item.put("name", resolver.name);
                item.put("address", resolver.address);
                item.put("provider", resolver.provider);
                manualArray.put(item);
            }
            object.put("manual", manualArray);
        } catch (Exception ignored) {
            // primitives only
        }
        return object;
    }

    public static DiscoverySpec fromJson(JSONObject object) {
        Builder builder = builder();
        if (object == null) return builder.build();
        try {
            builder.mode(Mode.valueOf(object.optString("mode", Mode.ADAPTIVE.name())));
            JSONArray groups = object.optJSONArray("countries");
            if (groups != null) {
                Set<String> set = new LinkedHashSet<>();
                for (int i = 0; i < groups.length(); i++) set.add(groups.optString(i));
                builder.countries(set);
            }
            builder.ranges(object.optString("ranges", ""));
            builder.exclusions(object.optString("exclusions", ""));
            builder.maxResolvers(object.optInt("max", DEFAULT_MAX_RESOLVERS));
            builder.perCountry(object.optInt("perCountry", DEFAULT_PER_COUNTRY));
            builder.rangeCandidates(object.optInt("rangeCandidates", DEFAULT_RANGE_CANDIDATES));
            builder.screenSamples(object.optInt("screenSamples", DEFAULT_SCREEN_SAMPLES));
            builder.deepSamples(object.optInt("deepSamples", DEFAULT_DEEP_SAMPLES));
            builder.includeIpv6(object.optBoolean("ipv6", true));
            builder.detectCountries(object.optBoolean("detect", true));
            builder.resume(object.optBoolean("resume", true));
            builder.seed(object.optLong("seed", 1L));
            JSONArray manualArray = object.optJSONArray("manual");
            if (manualArray != null) {
                List<Resolver> manual = new ArrayList<>();
                for (int i = 0; i < manualArray.length(); i++) {
                    JSONObject item = manualArray.optJSONObject(i);
                    if (item == null) continue;
                    manual.add(new Resolver(item.optString("name"), item.optString("address"),
                            item.optString("provider", "manual"), false));
                }
                builder.manual(manual);
            }
        } catch (Exception ignored) {
            // A corrupt saved profile falls back to defaults rather than crashing.
        }
        return builder.build();
    }

    public static final class Builder {
        private Mode mode = Mode.ADAPTIVE;
        private final Set<String> countries = new LinkedHashSet<>();
        private String rangesText = "";
        private String exclusionsText = "";
        private List<Resolver> manual = new ArrayList<>();
        private int maxResolvers = DEFAULT_MAX_RESOLVERS;
        private int perCountry = DEFAULT_PER_COUNTRY;
        private int rangeCandidates = DEFAULT_RANGE_CANDIDATES;
        private int screenSamples = DEFAULT_SCREEN_SAMPLES;
        private int deepSamples = DEFAULT_DEEP_SAMPLES;
        private boolean includeIpv6 = true;
        private boolean detectCountries = true;
        private boolean resume = true;
        private long seed = 1L;

        public Builder mode(Mode value) {
            if (value != null) this.mode = value;
            return this;
        }

        public Builder countries(Set<String> value) {
            this.countries.clear();
            if (value != null) this.countries.addAll(value);
            return this;
        }

        public Builder toggleCountry(String code) {
            if (code == null) return this;
            if (!countries.remove(code)) countries.add(code);
            return this;
        }

        public Builder ranges(String value) {
            this.rangesText = value == null ? "" : value;
            return this;
        }

        public Builder exclusions(String value) {
            this.exclusionsText = value == null ? "" : value;
            return this;
        }

        public Builder manual(List<Resolver> value) {
            this.manual = value == null ? new ArrayList<Resolver>() : new ArrayList<>(value);
            return this;
        }

        public Builder maxResolvers(int value) {
            this.maxResolvers = value;
            return this;
        }

        public Builder perCountry(int value) {
            this.perCountry = value;
            return this;
        }

        public Builder rangeCandidates(int value) {
            this.rangeCandidates = value;
            return this;
        }

        public Builder screenSamples(int value) {
            this.screenSamples = value;
            return this;
        }

        public Builder deepSamples(int value) {
            this.deepSamples = value;
            return this;
        }

        public Builder includeIpv6(boolean value) {
            this.includeIpv6 = value;
            return this;
        }

        public Builder detectCountries(boolean value) {
            this.detectCountries = value;
            return this;
        }

        public Builder resume(boolean value) {
            this.resume = value;
            return this;
        }

        public Builder seed(long value) {
            this.seed = value;
            return this;
        }

        public DiscoverySpec build() {
            return new DiscoverySpec(this);
        }
    }
}
