package com.onlyicing.dnsconsole.engine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The recorded result of a country detection: every lookup, which sources answered,
 * whether they agreed, and the resulting confidence.
 *
 * <p>The app never presents a country as certain when the sources split or when there
 * is no data: {@link #confidence} is {@code UNKNOWN} for an unavailable result and
 * {@code LOW} whenever the answers disagree, even if one code is a majority.</p>
 */
public final class CountryVerdict {

    public enum Consistency {
        /** Every repeat and every source returned the same code. */
        UNANIMOUS,
        /** A clear majority of the answers agree. */
        MAJORITY,
        /** Sources or repeats returned different countries. */
        DISAGREEMENT,
        /** No source returned a usable country. */
        UNAVAILABLE
    }

    public enum Confidence {
        HIGH, MEDIUM, LOW, UNKNOWN;

        public String label() {
            switch (this) {
                case HIGH: return "high";
                case MEDIUM: return "medium";
                case LOW: return "low";
                default: return "unknown";
            }
        }
    }

    /** One lookup attempt (repeat × source). */
    public static final class Attempt {
        public final int repeat;
        public final String source;
        public final String countryCode;
        public final boolean ok;
        public final String detail;

        public Attempt(int repeat, String source, String countryCode, boolean ok, String detail) {
            this.repeat = repeat;
            this.source = source;
            this.countryCode = countryCode;
            this.ok = ok;
            this.detail = detail == null ? "" : detail;
        }

        public String describe() {
            return "repeat " + (repeat + 1) + " · " + source + " · "
                    + (ok ? countryCode : "unavailable" + (detail.isEmpty() ? "" : " (" + detail + ")"));
        }
    }

    public final String address;
    /** Two-letter code, or null when nothing usable came back. */
    public final String countryCode;
    public final String countryName;
    public final Consistency consistency;
    public final Confidence confidence;
    public final List<String> sourcesAnswered;
    public final List<String> sourcesConflicting;
    public final List<Attempt> attempts;
    public final int repeats;
    public final long detectedAt;

    public CountryVerdict(String address, String countryCode, String countryName,
                          Consistency consistency, Confidence confidence,
                          List<String> sourcesAnswered, List<String> sourcesConflicting,
                          List<Attempt> attempts, int repeats, long detectedAt) {
        this.address = address;
        this.countryCode = countryCode;
        this.countryName = countryName == null && countryCode != null
                ? CountryCatalog.countryName(countryCode) : countryName;
        this.consistency = consistency;
        this.confidence = confidence;
        this.sourcesAnswered = Collections.unmodifiableList(new ArrayList<>(sourcesAnswered));
        this.sourcesConflicting = Collections.unmodifiableList(new ArrayList<>(sourcesConflicting));
        this.attempts = Collections.unmodifiableList(new ArrayList<>(attempts));
        this.repeats = repeats;
        this.detectedAt = detectedAt;
    }

    public static CountryVerdict unknown(String address, String reason) {
        List<Attempt> attempts = new ArrayList<>();
        attempts.add(new Attempt(0, "none", null, false, reason));
        return new CountryVerdict(address, null, null, Consistency.UNAVAILABLE, Confidence.UNKNOWN,
                new ArrayList<String>(), new ArrayList<String>(), attempts, 0,
                System.currentTimeMillis());
    }

    public boolean known() {
        return countryCode != null && confidence != Confidence.UNKNOWN;
    }

    /** Compact label such as {@code DE · medium} or {@code unknown}. */
    public String label() {
        if (!known()) return "unknown";
        return countryCode + " · " + confidence.label();
    }

    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append(address).append(" → ").append(known() ? countryName + " (" + countryCode + ")" : "unknown")
                .append('\n');
        sb.append("Consistency: ").append(consistency.name().toLowerCase(Locale.ROOT))
                .append(" · confidence: ").append(confidence.label()).append('\n');
        sb.append("Repeats: ").append(repeats).append(" · sources answered: ")
                .append(sourcesAnswered.isEmpty() ? "none" : join(sourcesAnswered)).append('\n');
        if (!sourcesConflicting.isEmpty()) {
            sb.append("Sources that disagreed: ").append(join(sourcesConflicting)).append('\n');
        }
        sb.append("Lookups:\n");
        for (Attempt attempt : attempts) sb.append("  ").append(attempt.describe()).append('\n');
        return sb.toString();
    }

    private static String join(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (String value : values) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(value);
        }
        return sb.toString();
    }

    /** Frequency table of the usable codes, in first-seen order. */
    public Map<String, Integer> counts() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Attempt attempt : attempts) {
            if (!attempt.ok || attempt.countryCode == null) continue;
            Integer current = out.get(attempt.countryCode);
            out.put(attempt.countryCode, current == null ? 1 : current + 1);
        }
        return out;
    }

    public JSONObject toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put("address", address);
            if (countryCode != null) object.put("code", countryCode);
            object.put("consistency", consistency.name());
            object.put("confidence", confidence.name());
            object.put("repeats", repeats);
            object.put("at", detectedAt);
            JSONArray answered = new JSONArray();
            for (String value : sourcesAnswered) answered.put(value);
            object.put("sources", answered);
            JSONArray conflict = new JSONArray();
            for (String value : sourcesConflicting) conflict.put(value);
            object.put("conflict", conflict);
            JSONArray list = new JSONArray();
            for (Attempt attempt : attempts) {
                JSONObject item = new JSONObject();
                item.put("repeat", attempt.repeat);
                item.put("source", attempt.source);
                if (attempt.countryCode != null) item.put("code", attempt.countryCode);
                item.put("ok", attempt.ok);
                item.put("detail", attempt.detail);
                list.put(item);
            }
            object.put("attempts", list);
        } catch (Exception ignored) {
            // All values are primitives; this cannot fail in practice.
        }
        return object;
    }

    public static CountryVerdict fromJson(JSONObject object) {
        if (object == null) return null;
        List<Attempt> attempts = new ArrayList<>();
        JSONArray list = object.optJSONArray("attempts");
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                attempts.add(new Attempt(item.optInt("repeat"), item.optString("source"),
                        item.optString("code", null), item.optBoolean("ok"),
                        item.optString("detail", "")));
            }
        }
        List<String> answered = new ArrayList<>();
        JSONArray sources = object.optJSONArray("sources");
        if (sources != null) {
            for (int i = 0; i < sources.length(); i++) answered.add(sources.optString(i));
        }
        List<String> conflict = new ArrayList<>();
        JSONArray conflicts = object.optJSONArray("conflict");
        if (conflicts != null) {
            for (int i = 0; i < conflicts.length(); i++) conflict.add(conflicts.optString(i));
        }
        String code = object.optString("code", null);
        if (code != null && code.trim().isEmpty()) code = null;
        return new CountryVerdict(object.optString("address"), code,
                code == null ? null : CountryCatalog.countryName(code),
                Consistency.valueOf(object.optString("consistency", "UNAVAILABLE")),
                Confidence.valueOf(object.optString("confidence", "UNKNOWN")),
                answered, conflict, attempts, object.optInt("repeats"),
                object.optLong("at"));
    }
}
