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
 * <p>The app never presents a country as certain when the sources split or when there is
 * no data: {@link #confidence} is {@code UNKNOWN} for an unavailable result and
 * {@code LOW} whenever the answers disagree, even if one code is a majority. Every
 * failure also keeps its {@link GeoSource.Kind}, so "not started", "timeout",
 * "HTTP/API failure", "parsing failure" and "no usable result" stay distinguishable
 * instead of collapsing into one silent "unknown".</p>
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

    /**
     * The persisted freshness/verifiability state of a record.
     *
     * <p>{@link #FRESH} and {@link #STALE} are the only states that may show a flag.
     * {@link #STALE} keeps the last known valid country, dimmed and explicitly labelled;
     * the other states never borrow a previous country.</p>
     */
    public enum Status {
        FRESH, STALE, DISPUTED, FAILED, UNKNOWN, PRIVATE
    }

    /** One lookup attempt (repeat × source). */
    public static final class Attempt {
        public final int repeat;
        public final String source;
        public final String countryCode;
        public final boolean ok;
        public final String detail;
        public final GeoSource.Kind kind;

        public Attempt(int repeat, String source, String countryCode, boolean ok, String detail) {
            this(repeat, source, countryCode, ok, detail,
                    ok ? GeoSource.Kind.OK : GeoSource.Kind.ERROR);
        }

        public Attempt(int repeat, String source, String countryCode, boolean ok, String detail,
                       GeoSource.Kind kind) {
            this.repeat = repeat;
            this.source = source;
            this.countryCode = countryCode;
            this.ok = ok;
            this.detail = detail == null ? "" : detail;
            this.kind = kind == null ? (ok ? GeoSource.Kind.OK : GeoSource.Kind.ERROR) : kind;
        }

        public String describe() {
            if (ok) return "repeat " + (repeat + 1) + " · " + source + " · " + countryCode;
            return "repeat " + (repeat + 1) + " · " + source + " · " + kindLabel(kind)
                    + (detail.isEmpty() ? "" : " (" + detail + ")");
        }
    }

    public static String kindLabel(GeoSource.Kind kind) {
        if (kind == null) return "failure";
        switch (kind) {
            case OK: return "ok";
            case TIMEOUT: return "timeout";
            case HTTP: return "http failure";
            case PARSE: return "parsing failure";
            case NO_COUNTRY: return "no country";
            case PRIVATE: return "private address";
            case CANCELLED: return "cancelled";
            case SKIPPED: return "not attempted";
            default: return "failure";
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
    /** True when the per-resolver budget or a cancellation stopped the repeats early. */
    public final boolean truncated;
    /** Region name, only when a source actually returned one; otherwise null. */
    public final String region;
    /** Persisted status; the wall-clock view is {@link #statusAt(long)}. */
    public final Status status;
    /** Why the last refresh failed, or "" — kept separately from the last valid answer. */
    public final String lastError;

    public CountryVerdict(String address, String countryCode, String countryName,
                          Consistency consistency, Confidence confidence,
                          List<String> sourcesAnswered, List<String> sourcesConflicting,
                          List<Attempt> attempts, int repeats, long detectedAt) {
        this(address, countryCode, countryName, consistency, confidence, sourcesAnswered,
                sourcesConflicting, attempts, repeats, detectedAt, false);
    }

    public CountryVerdict(String address, String countryCode, String countryName,
                          Consistency consistency, Confidence confidence,
                          List<String> sourcesAnswered, List<String> sourcesConflicting,
                          List<Attempt> attempts, int repeats, long detectedAt, boolean truncated) {
        this(address, countryCode, countryName, consistency, confidence, sourcesAnswered,
                sourcesConflicting, attempts, repeats, detectedAt, truncated, null, null, "");
    }

    public CountryVerdict(String address, String countryCode, String countryName,
                          Consistency consistency, Confidence confidence,
                          List<String> sourcesAnswered, List<String> sourcesConflicting,
                          List<Attempt> attempts, int repeats, long detectedAt, boolean truncated,
                          String region, Status status, String lastError) {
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
        this.truncated = truncated;
        this.region = region == null || region.trim().isEmpty() ? null : region.trim();
        this.lastError = lastError == null ? "" : lastError;
        this.status = status != null ? status : initialStatus(consistency, countryCode);
    }

    private static Status initialStatus(Consistency consistency, String countryCode) {
        if (countryCode == null) return null;
        if (consistency == Consistency.DISAGREEMENT) return Status.DISPUTED;
        return Status.FRESH;
    }

    public static CountryVerdict unknown(String address, String reason) {
        List<Attempt> attempts = new ArrayList<>();
        attempts.add(new Attempt(0, "none", null, false, reason, GeoSource.Kind.SKIPPED));
        return new CountryVerdict(address, null, null, Consistency.UNAVAILABLE, Confidence.UNKNOWN,
                new ArrayList<String>(), new ArrayList<String>(), attempts, 0,
                System.currentTimeMillis());
    }

    /** A private/reserved address: never queried, never displayed, permanently private. */
    public static CountryVerdict privateAddress(String address) {
        List<Attempt> attempts = new ArrayList<>();
        attempts.add(new Attempt(0, "none", null, false,
                "private, loopback or reserved address", GeoSource.Kind.PRIVATE));
        return new CountryVerdict(address, null, null, Consistency.UNAVAILABLE,
                Confidence.UNKNOWN, new ArrayList<String>(), new ArrayList<String>(),
                attempts, 0, System.currentTimeMillis(), false, null, Status.PRIVATE, "");
    }

    /** A cancellation: distinguished from "nothing answered" on purpose. */
    public static CountryVerdict cancelled(String address, List<Attempt> attempts, int repeats) {
        return new CountryVerdict(address, null, null, Consistency.UNAVAILABLE,
                Confidence.UNKNOWN, new ArrayList<String>(), new ArrayList<String>(),
                attempts, repeats, System.currentTimeMillis(), true);
    }

    public boolean known() {
        return countryCode != null && confidence != Confidence.UNKNOWN;
    }

    /** Compact label such as {@code DE · medium} or {@code unknown}. */
    public String label() {
        if (!known()) return "unknown";
        return countryCode + " · " + confidence.label();
    }

    /**
     * The state this record is in at {@code now}, combining the persisted status with the
     * expiry policy. Never invents freshness: a record whose window passed reads STALE.
     */
    public Status statusAt(long now) {
        if (status == Status.PRIVATE) return Status.PRIVATE;
        if (consistency == Consistency.DISAGREEMENT) return Status.DISPUTED;
        if (countryCode != null && confidence != Confidence.UNKNOWN) {
            if (status == Status.STALE) return Status.STALE;
            return CountryExpiry.isFresh(this, now) ? Status.FRESH : Status.STALE;
        }
        if (status == Status.FAILED) return Status.FAILED;
        if (allAttemptsPrivate()) return Status.PRIVATE;
        boolean attempted = false;
        for (Attempt attempt : attempts) {
            if (attempt.kind != GeoSource.Kind.SKIPPED
                    && attempt.kind != GeoSource.Kind.CANCELLED) {
                attempted = true;
                break;
            }
        }
        if (attempted) return Status.FAILED;
        return Status.UNKNOWN;
    }

    /** The code that may be displayed at {@code now}, or null for every non-displayable state. */
    public String displayCode(long now) {
        Status state = statusAt(now);
        if (state != Status.FRESH && state != Status.STALE) return null;
        return countryCode;
    }

    /** True when this record holds a usable, displayable country at {@code now}. */
    public boolean displayable(long now) {
        return displayCode(now) != null;
    }

    private boolean allAttemptsPrivate() {
        if (attempts.isEmpty()) return false;
        for (Attempt attempt : attempts) {
            if (attempt.kind != GeoSource.Kind.PRIVATE) return false;
        }
        return true;
    }

    /**
     * A failed refresh over a previously valid record: the country and its evidence are
     * kept, the timestamp moves to {@code now}, and the record reads STALE with the reason.
     */
    public CountryVerdict asStale(long now, String reason) {
        return new CountryVerdict(address, countryCode, countryName, consistency, confidence,
                sourcesAnswered, sourcesConflicting, attempts, repeats, now, truncated, region,
                Status.STALE, reason);
    }

    /** How many lookups produced a usable country. */
    public int okCount() {
        int ok = 0;
        for (Attempt attempt : attempts) if (attempt.ok) ok++;
        return ok;
    }

    /** How many lookups were actually attempted (skipped ones are not counted). */
    public int attemptedCount() {
        int count = 0;
        for (Attempt attempt : attempts) {
            if (attempt.kind != GeoSource.Kind.SKIPPED) count++;
        }
        return count;
    }

    /**
     * The classification used in logs and the UI: detected, sources disagree, cancelled,
     * timeout, HTTP/API failure, parsing failure, no usable country result or not started.
     */
    public String outcome() {
        if (attempts.isEmpty()) return "not started";
        if (known()) {
            return consistency == Consistency.DISAGREEMENT
                    ? "sources disagree" : "detected";
        }
        boolean cancelled = false;
        boolean timeout = false;
        boolean http = false;
        boolean parse = false;
        boolean noCountry = false;
        boolean skipped = false;
        for (Attempt attempt : attempts) {
            if (attempt.ok) continue;
            switch (attempt.kind) {
                case CANCELLED:
                    cancelled = true;
                    break;
                case TIMEOUT:
                    timeout = true;
                    break;
                case HTTP:
                    http = true;
                    break;
                case PARSE:
                    parse = true;
                    break;
                case NO_COUNTRY:
                case PRIVATE:
                    noCountry = true;
                    break;
                case SKIPPED:
                    skipped = true;
                    break;
                default:
                    break;
            }
        }
        if (cancelled) return "cancelled";
        if (timeout) return "timeout";
        if (http) return "HTTP/API failure";
        if (parse) return "parsing failure";
        if (noCountry) return "no usable country result";
        if (skipped) return "not started";
        return "no usable country result";
    }

    /** Short, de-duplicated reasons for the failed lookups, for logs and the detail view. */
    public String failureDetail() {
        List<String> out = new ArrayList<>();
        for (Attempt attempt : attempts) {
            if (attempt.ok) continue;
            String line = attempt.source + ": " + kindLabel(attempt.kind)
                    + (attempt.detail.isEmpty() ? "" : " (" + attempt.detail + ")");
            if (!out.contains(line)) out.add(line);
            if (out.size() >= 3) break;
        }
        StringBuilder sb = new StringBuilder();
        for (String line : out) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(line);
        }
        return sb.toString();
    }

    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append(address).append(" → ").append(known() ? countryName + " (" + countryCode + ")" : "unknown")
                .append('\n');
        sb.append("Outcome: ").append(outcome())
                .append(" · consistency: ").append(consistency.name().toLowerCase(Locale.ROOT))
                .append(" · confidence: ").append(confidence.label()).append('\n');
        sb.append("Repeats: ").append(repeats).append(" · lookups: ").append(okCount())
                .append('/').append(attemptedCount()).append(" usable · sources answered: ")
                .append(sourcesAnswered.isEmpty() ? "none" : join(sourcesAnswered)).append('\n');
        if (truncated) sb.append("The per-resolver budget stopped the repeats early.\n");
        if (!sourcesConflicting.isEmpty()) {
            sb.append("Sources that disagreed: ").append(join(sourcesConflicting)).append('\n');
        }
        String failures = failureDetail();
        if (!failures.isEmpty()) sb.append("Failures: ").append(failures).append('\n');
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
            if (countryName != null) object.put("name", countryName);
            object.put("consistency", consistency.name());
            object.put("confidence", confidence.name());
            object.put("repeats", repeats);
            object.put("at", detectedAt);
            object.put("truncated", truncated);
            if (region != null) object.put("region", region);
            if (status != null) object.put("status", status.name());
            if (!lastError.isEmpty()) object.put("error", lastError);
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
                item.put("kind", attempt.kind.name());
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
                GeoSource.Kind kind;
                try {
                    kind = GeoSource.Kind.valueOf(item.optString("kind", "ERROR"));
                } catch (IllegalArgumentException e) {
                    kind = item.optBoolean("ok") ? GeoSource.Kind.OK : GeoSource.Kind.ERROR;
                }
                attempts.add(new Attempt(item.optInt("repeat"), item.optString("source"),
                        item.optString("code", null), item.optBoolean("ok"),
                        item.optString("detail", ""), kind));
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
        CountryVerdict.Consistency consistency;
        CountryVerdict.Confidence confidence;
        try {
            consistency = Consistency.valueOf(object.optString("consistency", "UNAVAILABLE"));
        } catch (IllegalArgumentException e) {
            consistency = Consistency.UNAVAILABLE;
        }
        try {
            confidence = Confidence.valueOf(object.optString("confidence", "UNKNOWN"));
        } catch (IllegalArgumentException e) {
            confidence = Confidence.UNKNOWN;
        }
        Status status = null;
        String rawStatus = object.optString("status", "");
        if (!rawStatus.isEmpty()) {
            try {
                status = Status.valueOf(rawStatus);
            } catch (IllegalArgumentException e) {
                status = null;
            }
        }
        String storedName = object.optString("name", null);
        if (storedName != null && storedName.trim().isEmpty()) storedName = null;
        return new CountryVerdict(object.optString("address"), code,
                storedName != null ? storedName : code == null ? null : CountryCatalog.countryName(code),
                consistency, confidence, answered, conflict, attempts,
                object.optInt("repeats"), object.optLong("at"),
                object.optBoolean("truncated", false),
                object.optString("region", null), status, object.optString("error", ""));
    }
}
