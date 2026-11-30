package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * MTU diagnostics that only reports what it measured.
 *
 * <p><b>Local MTU</b> comes from {@code LinkProperties.getMtu()} (falling back to
 * {@code NetworkInterface.getMTU()}), which the platform reports for the interface a path
 * runs on.</p>
 *
 * <p><b>Path MTU</b> cannot be discovered by sending DF-marked ICMP or raw packets on
 * Android without root, and a VPN tunnel's overhead is invisible from user space. What is
 * permitted: pad a DNS question with the EDNS0 padding option (RFC 7830) and see whether a
 * reply still arrives. A reply proves the padded query traversed the path in both
 * directions, so the largest answered size is a <em>lower bound</em> on the usable payload.
 * It is reported as an estimate with its methodology, never as a fabricated path MTU.</p>
 */
public final class MtuDiagnostics {

    public enum Confidence { MEASURED, ESTIMATED, UNKNOWN }

    /** Supplies one payload-size probe; implemented over {@link DnsProber} on device. */
    public interface SizeProbe {
        DnsProber.SizeProbe probe(int bytes);
    }

    public static final int IPV6_MIN_MTU = 1280;

    public static final class Result {
        public final String pathLabel;
        public final String destination;
        public final String family;
        public final int localMtu;
        public final String localSource;
        public final Confidence localConfidence;
        public final int pathMtuLowerBound;
        public final Confidence pathConfidence;
        public final int probedMax;
        public final String method;
        public final String note;
        public final List<DnsProber.SizeProbe> probes;

        Result(String pathLabel, String destination, String family, int localMtu, String localSource,
               Confidence localConfidence, int pathMtuLowerBound, Confidence pathConfidence,
               int probedMax, String method, String note, List<DnsProber.SizeProbe> probes) {
            this.pathLabel = pathLabel;
            this.destination = destination;
            this.family = family;
            this.localMtu = localMtu;
            this.localSource = localSource == null ? "" : localSource;
            this.localConfidence = localConfidence;
            this.pathMtuLowerBound = pathMtuLowerBound;
            this.pathConfidence = pathConfidence;
            this.probedMax = probedMax;
            this.method = method;
            this.note = note;
            this.probes = Collections.unmodifiableList(new ArrayList<>(probes));
        }

        /** Best usable payload estimate: the smaller of the measured local MTU and the probe bound. */
        public int effectiveMtu() {
            if (localMtu > 0 && pathMtuLowerBound > 0) return Math.min(localMtu, pathMtuLowerBound);
            if (pathMtuLowerBound > 0) return pathMtuLowerBound;
            return localMtu;
        }

        public Confidence effectiveConfidence() {
            // A locally measured interface MTU is a measured value; the padded-query sweep is
            // only ever a lower bound, and an unanswered sweep adds no information at all.
            if (localConfidence == Confidence.MEASURED) return Confidence.MEASURED;
            if (pathConfidence == Confidence.ESTIMATED) return Confidence.ESTIMATED;
            return pathConfidence == Confidence.MEASURED ? Confidence.MEASURED : Confidence.UNKNOWN;
        }

        public String localText() {
            return localMtu > 0 ? localMtu + " bytes" : "Unknown";
        }

        public String pathText() {
            return pathMtuLowerBound > 0 ? "≥ " + pathMtuLowerBound + " bytes" : "Unknown";
        }

        public String confidenceText() {
            switch (effectiveConfidence()) {
                case MEASURED:
                    return "measured";
                case ESTIMATED:
                    return "estimated (lower bound)";
                default:
                    return "unknown";
            }
        }

        public String describe() {
            return pathLabel + ": local " + localText() + " · path " + pathText()
                    + " · " + confidenceText();
        }
    }

    private MtuDiagnostics() {
    }

    public static Result unknown(String pathLabel, String destination, String reason) {
        return new Result(pathLabel, destination, "IPv4", 0, "", Confidence.UNKNOWN, 0,
                Confidence.UNKNOWN, 0,
                "no measurement", reason, Collections.<DnsProber.SizeProbe>emptyList());
    }

    /**
     * Runs the payload sweep from largest to smallest and reports the largest size that got
     * a reply. Stops at the first success so a working path costs one query.
     */
    public static Result measure(String pathLabel, String destination, String family,
                                 int localMtu, String localSource, SizeProbe probe, int[] sizes) {
        List<DnsProber.SizeProbe> results = new ArrayList<>();
        int bound = 0;
        int attempted = 0;
        String lastDetail = "";
        for (int size : sizes) {
            if (localMtu > 0 && size > localMtu) continue;
            attempted++;
            DnsProber.SizeProbe reply = probe.probe(size);
            results.add(reply);
            lastDetail = reply.detail;
            if (reply.replied) {
                bound = Math.max(bound, reply.bytes);
                break;
            }
        }
        String method = "EDNS0-padded DNS query sweep (" + join(sizes) + " bytes)";
        String note;
        Confidence pathConfidence;
        if (bound > 0) {
            pathConfidence = Confidence.ESTIMATED;
            note = "Largest padded query that was answered: " + bound + " bytes. A reply proves the"
                    + " datagram traversed the path in both directions, so this is a lower bound,"
                    + " not a full path-MTU discovery. Resolvers may also refuse padded queries.";
        } else if (attempted == 0) {
            pathConfidence = Confidence.UNKNOWN;
            note = "No probe fitted under the local MTU; nothing was sent.";
        } else {
            pathConfidence = Confidence.UNKNOWN;
            note = "No reply at any probed size (" + lastDetail + "). Either the resolver ignores"
                    + " padded queries or the path drops large datagrams; no MTU value is claimed.";
        }
        Confidence localConfidence = localMtu > 0 ? Confidence.MEASURED : Confidence.UNKNOWN;
        String localNote = localMtu > 0 ? localSource : "the platform reported no interface MTU";
        return new Result(pathLabel, destination, family, localMtu, localNote, localConfidence,
                bound, pathConfidence, attempted == 0 ? 0 : sizes[0], method, note, results);
    }

    /** Overhead of the VPN path relative to Direct, or null when either side is unknown. */
    public static Integer vpnOverhead(Result vpn, Result direct) {
        if (vpn == null || direct == null) return null;
        int v = vpn.effectiveMtu();
        int d = direct.effectiveMtu();
        if (v <= 0 || d <= 0) return null;
        return d - v;
    }

    public static String overheadNote(Result vpn, Result direct) {
        Integer overhead = vpnOverhead(vpn, direct);
        if (overhead == null) {
            return "VPN vs Direct MTU: one or both values are unknown, no comparison is claimed.";
        }
        if (overhead <= 0) {
            return "VPN and Direct report the same usable payload (" + vpn.effectiveMtu()
                    + " bytes); the tunnel is not reducing the measured MTU.";
        }
        return "VPN carries " + overhead + " bytes less payload than Direct ("
                + vpn.effectiveMtu() + " vs " + direct.effectiveMtu()
                + " bytes). Datagrams larger than the VPN MTU must fragment or be dropped,"
                + " which is a common cause of stalled large UDP transfers.";
    }

    private static String join(int[] sizes) {
        StringBuilder sb = new StringBuilder();
        for (int size : sizes) {
            if (sb.length() > 0) sb.append('/');
            sb.append(size);
        }
        return sb.toString();
    }

    public static String familyOf(String address) {
        if (address == null) return "IPv4";
        String clean = address.trim();
        if (clean.startsWith("[")) return "IPv6";
        int colons = 0;
        for (int i = 0; i < clean.length(); i++) if (clean.charAt(i) == ':') colons++;
        return colons >= 2 ? "IPv6" : "IPv4";
    }

    public static String summarize(Result result) {
        if (result == null) return "Unknown";
        return String.format(Locale.US, "%s · %s (%s)", result.pathLabel,
                result.effectiveMtu() > 0 ? result.effectiveMtu() + " bytes" : "Unknown",
                result.confidenceText());
    }
}
