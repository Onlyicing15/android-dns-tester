package com.onlyicing.dnsconsole.engine;

/**
 * The cache policy for persisted country records.
 *
 * <p>Every threshold is a named constant and every function takes {@code now} as a
 * parameter, so no production path reads the wall clock here and all boundaries are
 * testable without sleeping. Nothing in this class schedules work: a record becoming
 * eligible only means a monitor run the user starts may re-query it.</p>
 */
public final class CountryExpiry {

    /** An agreed HIGH/MEDIUM answer (no unavailable or conflicting source) stays valid. */
    public static final long HIGH_FRESH_MS = 30L * 24L * 60L * 60L * 1000L;
    /** A single-source (LOW) answer is weaker evidence and expires sooner. */
    public static final long LOW_FRESH_MS = 7L * 24L * 60L * 60L * 1000L;
    /** A disputed record may be re-queried after a day, inside a user-initiated run. */
    public static final long DISPUTED_RECHECK_MS = 24L * 60L * 60L * 1000L;
    /** A failed/unavailable record may be retried after six hours. */
    public static final long FAILED_RECHECK_MS = 6L * 60L * 60L * 1000L;

    private CountryExpiry() {
    }

    /** How long a usable record stays fresh, by the evidence behind it. */
    public static long freshWindowMs(CountryVerdict verdict) {
        if (verdict == null) return FAILED_RECHECK_MS;
        if (verdict.confidence == CountryVerdict.Confidence.LOW) return LOW_FRESH_MS;
        return HIGH_FRESH_MS;
    }

    public static long ageMs(CountryVerdict verdict, long now) {
        if (verdict == null) return Long.MAX_VALUE;
        return Math.max(0L, now - verdict.detectedAt);
    }

    /** True when the record holds a code and its confidence window has not passed. */
    public static boolean isFresh(CountryVerdict verdict, long now) {
        if (verdict == null || verdict.countryCode == null) return false;
        if (verdict.consistency == CountryVerdict.Consistency.DISAGREEMENT) return false;
        if (verdict.status == CountryVerdict.Status.STALE) return false;
        return ageMs(verdict, now) < freshWindowMs(verdict);
    }

    /** True when the record holds a code but its freshness window has passed. */
    public static boolean isStale(CountryVerdict verdict, long now) {
        return verdict != null && verdict.countryCode != null
                && verdict.consistency != CountryVerdict.Consistency.DISAGREEMENT
                && !isFresh(verdict, now);
    }

    /**
     * Whether a user-initiated monitor run should spend a lookup on this record now.
     * A fresh record is never re-queried; disputed and failed records wait out their own
     * (shorter) windows. Private addresses are never queried.
     */
    public static boolean shouldRefresh(CountryVerdict verdict, long now) {
        if (verdict == null) return true;
        CountryVerdict.Status state = verdict.statusAt(now);
        switch (state) {
            case PRIVATE:
                return false;
            case FRESH:
                return false;
            case DISPUTED:
                return ageMs(verdict, now) >= DISPUTED_RECHECK_MS;
            case FAILED:
            case UNKNOWN:
                return ageMs(verdict, now) >= FAILED_RECHECK_MS;
            case STALE:
            default:
                return true;
        }
    }

    /** Status for a record loaded from an older schema: derived, never invented. */
    public static CountryVerdict.Status deriveStatus(CountryVerdict verdict, long now) {
        if (verdict == null) return CountryVerdict.Status.UNKNOWN;
        if (verdict.status == CountryVerdict.Status.PRIVATE) return CountryVerdict.Status.PRIVATE;
        if (verdict.consistency == CountryVerdict.Consistency.DISAGREEMENT) {
            return CountryVerdict.Status.DISPUTED;
        }
        if (verdict.countryCode == null) {
            return verdict.statusAt(now) == CountryVerdict.Status.PRIVATE
                    ? CountryVerdict.Status.PRIVATE : CountryVerdict.Status.FAILED;
        }
        return isFresh(verdict, now) ? CountryVerdict.Status.FRESH : CountryVerdict.Status.STALE;
    }

    /** Human explanation for a stale record, used by the row and the detail dialog. */
    public static String staleReason(CountryVerdict verdict, long now) {
        if (verdict == null) return "never checked";
        long days = ageMs(verdict, now) / (24L * 60L * 60L * 1000L);
        String window = verdict.confidence == CountryVerdict.Confidence.LOW
                ? "7 days" : "30 days";
        if (days >= 1) {
            return "last checked " + days + (days == 1 ? " day" : " days") + " ago"
                    + " (window " + window + ")";
        }
        long hours = ageMs(verdict, now) / (60L * 60L * 1000L);
        return "last checked " + Math.max(1, hours) + (hours == 1 ? " hour" : " hours") + " ago";
    }
}
