package com.onlyicing.dnsconsole.ui;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.ResultRow;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The compact text of one resolver row.
 *
 * <p>The table shows the metrics people otherwise open the detail dialog for: DNS median,
 * P95, jitter, loss, TCP handshake and the sample count, plus country with its confidence
 * and the ranking score. A metric that was not measured is rendered as an em dash, never
 * as zero: "0.0 ms" would be a fabricated measurement.</p>
 */
public final class ResultLine {

    /** Shown when a value was not measured. Not a zero, not a guess. */
    public static final String ABSENT = "—";

    private ResultLine() {
    }

    /**
     * Country with its detection state, or the explicit state word. Disputed, failed,
     * unknown and private rows never show a country, and stale rows always say so in
     * text — the dimmed flag is the second cue, not the guarantee.
     */
    public static String country(Resolver resolver) {
        if (resolver == null) return "unknown";
        String status = resolver.countryStatus == null ? "" : resolver.countryStatus;
        if (Resolver.STATUS_DISPUTED.equals(status)) return "disputed";
        if (Resolver.STATUS_FAILED.equals(status)) return "country unavailable";
        if (Resolver.STATUS_PRIVATE.equals(status)) return "private";
        if (Resolver.STATUS_STALE.equals(status) && resolver.hasCountry()) {
            return resolver.countryCode.toUpperCase(Locale.ROOT) + " · stale";
        }
        if (!resolver.hasCountry()) return "unknown";
        String code = resolver.countryCode.toUpperCase(Locale.ROOT);
        String confidence = resolver.countryConfidence == null
                ? "" : resolver.countryConfidence.trim();
        return confidence.isEmpty() ? code : code + " · " + confidence;
    }

    /** Verification or eligibility problem, or "" when the row is healthy. */
    public static String status(ResultRow row) {
        if (row == null) return "";
        if (row.hostCount > 0 && row.verifiedHosts < row.hostCount) return "NO ANSWER";
        if (!row.eligible) return "UNRANKED";
        return "";
    }

    /** Profile score, 100 = best fit. An unranked row has no score to show. */
    public static String score(ResultRow row) {
        if (row == null || !row.eligible) return ABSENT;
        long value = Math.round((1.0 - row.score) * 100.0);
        return "S " + Math.max(0, Math.min(100, value));
    }

    /** Terse metric tokens, each with its unit; unavailable values become {@link #ABSENT}. */
    public static List<String> tokens(ResultRow row) {
        List<String> parts = new ArrayList<>();
        if (row == null) return parts;
        boolean measured = !row.samples.isEmpty();
        parts.add("DNS " + (measured ? ms(row.median) : ABSENT));
        parts.add("P95 " + (measured ? ms(row.p95) : ABSENT));
        parts.add("JIT " + (row.samples.size() >= 2 ? ms(row.jitter) : ABSENT));
        parts.add("LOSS " + loss(row));
        parts.add("TCP " + (row.tcpMs > 0 ? ms(row.tcpMs) : ABSENT));
        parts.add("n " + row.samples.size());
        return parts;
    }

    /**
     * The full secondary line, with the status token (when there is a problem) and the
     * failure percentage coloured by severity.
     */
    public static CharSequence metrics(ResultRow row, UiSettings.Palette palette) {
        UiSettings.Palette colors = palette == null ? UiSettings.GRAPHITE : palette;
        SpannableStringBuilder out = new SpannableStringBuilder();
        String status = status(row);
        if (!status.isEmpty()) {
            int start = out.length();
            out.append(status);
            out.setSpan(new ForegroundColorSpan(row != null && row.hostCount > 0
                            && row.verifiedHosts < row.hostCount ? colors.err : colors.warn),
                    start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.append(" · ");
        }
        List<String> tokens = tokens(row);
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (i > 0) out.append(" · ");
            int start = out.length();
            out.append(token);
            if (token.startsWith("LOSS ")) {
                out.setSpan(new ForegroundColorSpan(lossColor(lossPercent(row), colors)),
                        start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return out;
    }

    static String ms(double value) {
        if (value <= 0) return ABSENT;
        return String.format(Locale.US, "%.1fms", value);
    }

    static String loss(ResultRow row) {
        int percent = lossPercent(row);
        return percent < 0 ? ABSENT : percent + "%";
    }

    /** -1 when nothing was attempted, otherwise 0–100. */
    static int lossPercent(ResultRow row) {
        if (row == null) return -1;
        int attempts = row.samples.size() + row.failures;
        if (attempts <= 0) return -1;
        return (int) Math.round(100.0 * row.failures / attempts);
    }

    private static int lossColor(int percent, UiSettings.Palette palette) {
        if (percent <= 0) return palette.ok;
        return percent < 50 ? palette.warn : palette.err;
    }
}
