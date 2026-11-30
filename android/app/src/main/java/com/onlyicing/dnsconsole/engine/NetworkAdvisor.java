package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns measured facts into short diagnostics. Every sentence is derived from a number or a
 * platform state that was actually observed; when a value is missing the finding says so
 * instead of guessing.
 */
public final class NetworkAdvisor {

    public static final class Finding {
        public final String severity;
        public final String title;
        public final String detail;

        public Finding(String severity, String title, String detail) {
            this.severity = severity;
            this.title = title;
            this.detail = detail;
        }

        public String line() {
            return title + (detail == null || detail.isEmpty() ? "" : " — " + detail);
        }
    }

    private NetworkAdvisor() {
    }

    public static List<Finding> analyze(NetworkFacts facts, ComparisonReport compare,
                                        MtuDiagnostics.Result vpnMtu, MtuDiagnostics.Result directMtu,
                                        String vpnBlocked, String directBlocked) {
        List<Finding> out = new ArrayList<>();
        if (facts == null || !facts.available) {
            out.add(new Finding("WARN", "Network state unavailable",
                    facts == null ? "no snapshot was taken" : facts.reason));
            return out;
        }
        NetworkFacts.PathInfo vpn = facts.vpn();
        NetworkFacts.PathInfo direct = facts.direct();
        if (vpn == null) {
            out.add(new Finding("INFO", "No VPN network is active",
                    "VPN path tests report Unavailable until a VPN is connected."));
        } else {
            out.add(new Finding("OK", "VPN detected", vpn.describe()));
        }
        if (direct == null) {
            out.add(new Finding("WARN", "No underlying non-VPN network",
                    "Direct testing is unavailable; results cannot be compared against a direct path."));
        } else {
            out.add(new Finding("OK", "Direct path candidate", direct.describe()));
        }
        if (vpnBlocked != null && !vpnBlocked.isEmpty()) {
            out.add(new Finding("WARN", "VPN path blocked", vpnBlocked));
        }
        if (directBlocked != null && !directBlocked.isEmpty()) {
            out.add(new Finding("WARN", "Direct path blocked",
                    directBlocked + " (VPN lockdown or an OEM restriction usually causes this)"));
        }
        if (compare != null && compare.hasBothPaths()) {
            for (ComparisonReport.Delta delta : compare.deltas) {
                if (!delta.bothMeasured()) continue;
                double ratio = delta.ratio();
                if (ratio >= 1.15) {
                    out.add(new Finding("WARN", "VPN adds latency for " + delta.resolver,
                            String.format(Locale.US, "%.1f ms vs %.1f ms direct (%.2f×, +%.0f%%)",
                                    delta.vpnMedian, delta.directMedian, ratio, (ratio - 1) * 100)));
                } else if (ratio <= 0.87) {
                    out.add(new Finding("INFO", "VPN is faster for " + delta.resolver,
                            String.format(Locale.US, "%.1f ms vs %.1f ms direct (%.2f×)",
                                    delta.vpnMedian, delta.directMedian, ratio)));
                }
            }
            if (compare.vpn != null && compare.direct != null) {
                int vpnLoss = compare.vpn.timeouts() + compare.vpn.connectionFailures();
                int directLoss = compare.direct.timeouts() + compare.direct.connectionFailures();
                if (vpnLoss > directLoss) {
                    out.add(new Finding("WARN", "More failed attempts over VPN",
                            vpnLoss + " vs " + directLoss + " on the direct path"));
                }
            }
        } else {
            out.add(new Finding("INFO", "No VPN/Direct comparison yet",
                    "Choose COMPARE to measure both paths with identical settings."));
        }
        Integer overhead = MtuDiagnostics.vpnOverhead(vpnMtu, directMtu);
        if (overhead != null && overhead > 0) {
            out.add(new Finding("INFO", "Tunnel overhead",
                    MtuDiagnostics.overheadNote(vpnMtu, directMtu)));
        } else if (vpnMtu != null && vpnMtu.effectiveMtu() <= MtuDiagnostics.IPV6_MIN_MTU
                && vpnMtu.effectiveMtu() > 0) {
            out.add(new Finding("INFO", "VPN MTU at the IPv6 minimum",
                    vpnMtu.effectiveMtu() + " bytes; IPv6 traffic cannot shrink further."));
        }
        return out;
    }

    /** Per-run warnings taken only from that run's counters. */
    public static List<String> warnings(RunSummary summary) {
        List<String> out = new ArrayList<>();
        if (summary == null || summary.isEmpty()) return out;
        int attempts = summary.successes() + summary.timeouts()
                + summary.connectionFailures() + summary.invalidReplies();
        if (attempts <= 0) return out;
        if (summary.connectionFailures() > 0) {
            out.add(summary.connectionFailures() + "/" + attempts
                    + " attempts failed at the connection level (path or resolver refused the socket).");
        }
        if (summary.invalidReplies() > 0) {
            out.add(summary.invalidReplies() + "/" + attempts
                    + " replies were malformed or did not match the question.");
        }
        double loss = 100.0 * summary.timeouts() / attempts;
        if (loss >= 5.0) {
            out.add(String.format(Locale.US, "%.1f%% of attempts timed out (%d of %d).",
                    loss, summary.timeouts(), attempts));
        }
        return out;
    }
}
