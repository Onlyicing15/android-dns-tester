package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns a finished run into short, factual notes. Every note is derived from the
 * measurements themselves; nothing is inferred about a resolver's operator, location
 * or policy.
 */
public final class Diagnostics {

    private Diagnostics() {}

    public static List<String> analyze(RunSummary summary, String targetKey) {
        List<String> notes = new ArrayList<>();
        if (summary == null) return notes;
        if (summary.units.isEmpty()) {
            notes.add("No measurements were collected. Check the network and run again.");
            return notes;
        }
        List<ResultRow> rows = summary.rowsFor(targetKey);
        if (rows.isEmpty()) {
            notes.add("No resolver produced a result for this target.");
            return notes;
        }
        if (summary.cancelled) {
            notes.add("Run was cancelled: results are partial.");
        }

        int eligible = 0;
        for (ResultRow row : rows) {
            if (row.eligible) eligible++;
        }
        if (eligible == 0) {
            notes.add("No resolver met the ranking rule (verified answer for every host, "
                    + Ranking.MIN_SAMPLES + "+ samples, 90%+ replies).");
        }

        ResultRow best = Ranking.best(rows);
        if (best != null) {
            if (best.median >= 100) {
                notes.add(String.format(Locale.US,
                        "Fastest eligible resolver is slow (%.0f ms median); the local network or Wi-Fi link is the likelier limit.",
                        best.median));
            }
            if (best.jitter > Math.max(10.0, best.median)) {
                notes.add(String.format(Locale.US,
                        "Jitter (%.1f ms) is larger than the median itself: single tests will be noisy.",
                        best.jitter));
            }
            if (best.failures > 0) {
                notes.add(String.format(Locale.US,
                        "Even the fastest resolver failed %d of %d attempts (%.0f%%).",
                        best.failures, best.attempts(), 100.0 - best.successRate * 100.0));
            }
        }

        double min = Double.MAX_VALUE;
        double max = 0;
        for (ResultRow row : rows) {
            if (!row.eligible) continue;
            min = Math.min(min, row.median);
            max = Math.max(max, row.median);
        }
        if (min != Double.MAX_VALUE && max - min >= 10) {
            notes.add(String.format(Locale.US,
                    "Eligible medians span %.1f ms (%.1f–%.1f ms); the gap is larger than typical sample noise.",
                    max - min, min, max));
        }

        boolean anyLoss = false;
        for (ResultRow row : rows) {
            if (row.successRate < 1.0) {
                anyLoss = true;
                break;
            }
        }
        if (anyLoss) {
            notes.add("At least one resolver did not answer every attempt; see FAIL per row and the log for error codes.");
        }

        EdgeResult edge = summary.edgeFor(targetKey);
        if (edge != null && !edge.hasMeasurement()) {
            notes.add("Endpoint connect was not measured ("
                    + (edge.error == null ? "unreachable" : edge.error)
                    + "); EST. totals are blank for this target.");
        }
        if (summary.config.samples < 5) {
            notes.add("Only " + summary.config.samples
                    + " samples per host: treat small differences as provisional.");
        }
        return notes;
    }

    /** One-line version for the results footer. */
    public static String line(List<String> notes) {
        if (notes.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("NOTES · ");
        for (int i = 0; i < notes.size(); i++) {
            if (i > 0) sb.append("  ·  ");
            sb.append(notes.get(i));
        }
        return sb.toString();
    }
}
