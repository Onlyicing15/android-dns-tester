package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * VPN vs Direct comparison for one target. Both sides come from real runs with the same
 * resolver set, sample count and timeout; nothing is extrapolated. A resolver measured on
 * only one path appears with the other side marked as not measured instead of being
 * silently averaged.
 */
public final class ComparisonReport {

    public static final class Delta {
        public final String resolver;
        public final String address;
        public final double vpnMedian;
        public final double directMedian;
        public final double vpnJitter;
        public final double directJitter;
        public final double vpnFailPct;
        public final double directFailPct;
        public final int vpnSamples;
        public final int directSamples;

        Delta(String resolver, String address, double vpnMedian, double directMedian,
              double vpnJitter, double directJitter, double vpnFailPct, double directFailPct,
              int vpnSamples, int directSamples) {
            this.resolver = resolver;
            this.address = address;
            this.vpnMedian = vpnMedian;
            this.directMedian = directMedian;
            this.vpnJitter = vpnJitter;
            this.directJitter = directJitter;
            this.vpnFailPct = vpnFailPct;
            this.directFailPct = directFailPct;
            this.vpnSamples = vpnSamples;
            this.directSamples = directSamples;
        }

        public boolean bothMeasured() {
            return vpnSamples > 0 && directSamples > 0 && vpnMedian > 0 && directMedian > 0;
        }

        /** VPN median divided by Direct median; NaN when either side has no samples. */
        public double ratio() {
            if (!bothMeasured()) return Double.NaN;
            return vpnMedian / directMedian;
        }

        public double extraMs() {
            if (!bothMeasured()) return Double.NaN;
            return vpnMedian - directMedian;
        }

        public String winner() {
            if (!bothMeasured()) return "not comparable";
            return vpnMedian < directMedian ? "VPN" : directMedian < vpnMedian ? "DIRECT" : "tie";
        }

        public String ratioText() {
            double ratio = ratio();
            if (Double.isNaN(ratio)) return "—";
            return String.format(Locale.US, "%.2f×", ratio);
        }

        public String extraText() {
            double extra = extraMs();
            if (Double.isNaN(extra)) return "—";
            return String.format(Locale.US, "%+.1f ms", extra);
        }
    }

    public final RunSummary vpn;
    public final RunSummary direct;
    public final String targetKey;
    public final List<Delta> deltas;

    private ComparisonReport(RunSummary vpn, RunSummary direct, String targetKey, List<Delta> deltas) {
        this.vpn = vpn;
        this.direct = direct;
        this.targetKey = targetKey;
        this.deltas = Collections.unmodifiableList(new ArrayList<>(deltas));
    }

    /**
     * Builds the comparison. {@code preferredTarget} picks the target tab; when it is null
     * the first target of the VPN run is used.
     */
    public static ComparisonReport build(RunSummary vpn, RunSummary direct, String preferredTarget) {
        String targetKey = preferredTarget;
        if (targetKey == null && vpn != null && !vpn.targets.isEmpty()) {
            targetKey = vpn.targets.get(0).key;
        }
        if (targetKey == null && direct != null && !direct.targets.isEmpty()) {
            targetKey = direct.targets.get(0).key;
        }
        List<Delta> deltas = new ArrayList<>();
        if (targetKey != null) {
            List<ResultRow> vpnRows = vpn == null ? Collections.<ResultRow>emptyList()
                    : vpn.rowsFor(targetKey);
            List<ResultRow> directRows = direct == null ? Collections.<ResultRow>emptyList()
                    : direct.rowsFor(targetKey);
            List<String> keys = new ArrayList<>();
            for (ResultRow row : vpnRows) if (!keys.contains(row.resolver.key())) keys.add(row.resolver.key());
            for (ResultRow row : directRows) if (!keys.contains(row.resolver.key())) keys.add(row.resolver.key());
            for (String key : keys) {
                ResultRow v = find(vpnRows, key);
                ResultRow d = find(directRows, key);
                ResultRow first = v != null ? v : d;
                deltas.add(new Delta(first.resolver.name, first.resolver.address,
                        v == null ? 0 : v.median, d == null ? 0 : d.median,
                        v == null ? 0 : v.jitter, d == null ? 0 : d.jitter,
                        v == null ? 0 : 100.0 - v.successRate * 100.0,
                        d == null ? 0 : 100.0 - d.successRate * 100.0,
                        v == null ? 0 : v.samples.size(),
                        d == null ? 0 : d.samples.size()));
            }
            Collections.sort(deltas, new java.util.Comparator<Delta>() {
                @Override
                public int compare(Delta a, Delta b) {
                    if (a.bothMeasured() != b.bothMeasured()) return a.bothMeasured() ? -1 : 1;
                    return Double.compare(a.vpnMedian + a.directMedian, b.vpnMedian + b.directMedian);
                }
            });
        }
        return new ComparisonReport(vpn, direct, targetKey, deltas);
    }

    private static ResultRow find(List<ResultRow> rows, String key) {
        for (ResultRow row : rows) if (row.resolver.key().equals(key)) return row;
        return null;
    }

    public boolean isEmpty() {
        return deltas.isEmpty();
    }

    public boolean hasBothPaths() {
        return vpn != null && direct != null;
    }

    /** One sentence from the measured numbers, or an honest statement that nothing is available. */
    public String headline() {
        if (!hasBothPaths()) {
            return "Run a COMPARE test to measure the same resolvers on VPN and Direct.";
        }
        Delta best = null;
        for (Delta delta : deltas) {
            if (!delta.bothMeasured()) continue;
            if (best == null || delta.vpnMedian + delta.directMedian < best.vpnMedian + best.directMedian) {
                best = delta;
            }
        }
        if (best == null) {
            return "Both runs finished, but no resolver was measured successfully on both paths.";
        }
        double ratio = best.ratio();
        String direction = ratio >= 1.0
                ? String.format(Locale.US, "VPN is %.0f%% slower", (ratio - 1.0) * 100.0)
                : String.format(Locale.US, "VPN is %.0f%% faster", (1.0 - ratio) * 100.0);
        return best.resolver + ": " + direction + " (VPN " + fmt(best.vpnMedian)
                + " ms vs Direct " + fmt(best.directMedian) + " ms).";
    }

    public List<String> findings() {
        List<String> out = new ArrayList<>();
        if (!hasBothPaths()) {
            out.add("VPN/Direct comparison has not been run yet.");
            return out;
        }
        if (vpn != null && vpn.connectionFailures() > 0 && direct != null
                && direct.connectionFailures() == 0) {
            out.add(vpn.connectionFailures() + " VPN attempts failed at the connection level while"
                    + " Direct had none: the tunnel may be blocking this resolver.");
        }
        int notComparable = 0;
        for (Delta delta : deltas) if (!delta.bothMeasured()) notComparable++;
        if (notComparable > 0) {
            out.add(notComparable + " resolver(s) were not measured on both paths and are marked"
                    + " not comparable rather than averaged.");
        }
        return out;
    }

    /** CSV with network context, ready to copy off the device. */
    public String csv() {
        StringBuilder sb = new StringBuilder();
        sb.append("path,target,resolver,address,median_ms,jitter_ms,p95_ms,fail_pct,samples,")
                .append("timeouts,conn_failures,invalid,rank,eligible,network\n");
        appendRun(sb, vpn, "VPN");
        appendRun(sb, direct, "DIRECT");
        sb.append("\ncomparison,target,resolver,address,vpn_median_ms,direct_median_ms,")
                .append("vpn_minus_direct_ms,ratio,winner\n");
        for (Delta delta : deltas) {
            sb.append("VPN_vs_DIRECT,").append(csvField(targetKey)).append(',')
                    .append(csvField(delta.resolver)).append(',')
                    .append(csvField(delta.address)).append(',')
                    .append(delta.vpnSamples > 0 ? fmt(delta.vpnMedian) : "").append(',')
                    .append(delta.directSamples > 0 ? fmt(delta.directMedian) : "").append(',')
                    .append(Double.isNaN(delta.extraMs()) ? "" : fmt(delta.extraMs())).append(',')
                    .append(Double.isNaN(delta.ratio()) ? "" : String.format(Locale.US, "%.3f", delta.ratio()))
                    .append(',').append(delta.winner()).append('\n');
        }
        return sb.toString();
    }

    private void appendRun(StringBuilder sb, RunSummary summary, String path) {
        if (summary == null) return;
        for (TargetService target : summary.targets) {
            for (ResultRow row : summary.rowsFor(target.key)) {
                sb.append(path).append(',')
                        .append(csvField(target.name)).append(',')
                        .append(csvField(row.resolver.name)).append(',')
                        .append(csvField(row.resolver.address)).append(',')
                        .append(fmt(row.median)).append(',')
                        .append(fmt(row.jitter)).append(',')
                        .append(fmt(row.p95)).append(',')
                        .append(fmt(100.0 - row.successRate * 100.0)).append(',')
                        .append(row.samples.size()).append(',')
                        .append(countTimeouts(summary, row)).append(',')
                        .append(countConn(summary, row)).append(',')
                        .append(countInvalid(summary, row)).append(',')
                        .append(row.rank).append(',')
                        .append(row.eligible ? "yes" : "no").append(',')
                        .append(csvField(summary.pathLabel)).append('\n');
            }
        }
    }

    private static int countTimeouts(RunSummary summary, ResultRow row) {
        int total = 0;
        for (UnitResult unit : summary.units) {
            if (unit.resolver.key().equals(row.resolver.key())
                    && unit.target.key.equals(row.target.key)) total += unit.timeouts;
        }
        return total;
    }

    private static int countConn(RunSummary summary, ResultRow row) {
        int total = 0;
        for (UnitResult unit : summary.units) {
            if (unit.resolver.key().equals(row.resolver.key())
                    && unit.target.key.equals(row.target.key)) total += unit.connectionFailures;
        }
        return total;
    }

    private static int countInvalid(RunSummary summary, ResultRow row) {
        int total = 0;
        for (UnitResult unit : summary.units) {
            if (unit.resolver.key().equals(row.resolver.key())
                    && unit.target.key.equals(row.target.key)) total += unit.invalidReplies;
        }
        return total;
    }

    private static String fmt(double value) {
        return String.format(Locale.US, "%.1f", value);
    }

    private static String csvField(String value) {
        String clean = value == null ? "" : value;
        if (clean.indexOf(',') >= 0 || clean.indexOf('"') >= 0) {
            return '"' + clean.replace("\"", "\"\"") + '"';
        }
        return clean;
    }
}
