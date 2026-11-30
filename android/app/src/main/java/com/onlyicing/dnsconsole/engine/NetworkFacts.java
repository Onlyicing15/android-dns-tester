package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Snapshot of the device's networks at the moment a run starts. Holds only facts read
 * from the platform (transports, interface, MTU, validation) plus an opaque reference to
 * the platform network object; no section of the app invents a network that is not there.
 */
public final class NetworkFacts {

    /** One network as reported by ConnectivityManager. */
    public static final class PathInfo {
        /** {@code android.net.Network} on device; null in pure unit tests. */
        public final Object ref;
        public final String label;
        public final String transports;
        public final String iface;
        public final boolean vpn;
        public final boolean internet;
        public final boolean validated;
        public final boolean active;
        public final boolean metered;
        public final int mtu;
        public final String mtuSource;

        public PathInfo(Object ref, String label, String transports, String iface, boolean vpn,
                        boolean internet, boolean validated, boolean active, boolean metered,
                        int mtu, String mtuSource) {
            this.ref = ref;
            this.label = label;
            this.transports = transports == null ? "" : transports;
            this.iface = iface;
            this.vpn = vpn;
            this.internet = internet;
            this.validated = validated;
            this.active = active;
            this.metered = metered;
            this.mtu = mtu;
            this.mtuSource = mtuSource;
        }

        /** A non-VPN network that can carry internet traffic: the Direct candidate. */
        public boolean isDirectCandidate() {
            return !vpn && internet;
        }

        public String mtuText() {
            return mtu > 0 ? mtu + " MTU" : "MTU unknown";
        }

        public String describe() {
            StringBuilder sb = new StringBuilder();
            sb.append(transports.isEmpty() ? "network" : transports);
            if (iface != null && !iface.isEmpty()) sb.append(" · ").append(iface);
            sb.append(" · ").append(mtuText());
            if (vpn) sb.append(" · VPN");
            if (!validated) sb.append(" · not validated");
            return sb.toString();
        }
    }

    public final List<PathInfo> paths;
    public final boolean available;
    public final String reason;

    private NetworkFacts(List<PathInfo> paths, boolean available, String reason) {
        this.paths = Collections.unmodifiableList(new ArrayList<>(paths));
        this.available = available;
        this.reason = reason == null ? "" : reason;
    }

    public static NetworkFacts of(List<PathInfo> paths) {
        return new NetworkFacts(paths, true, "");
    }

    public static NetworkFacts unavailable(String reason) {
        return new NetworkFacts(new ArrayList<PathInfo>(), false, reason);
    }

    public PathInfo active() {
        for (PathInfo info : paths) if (info.active) return info;
        return null;
    }

    public PathInfo vpn() {
        PathInfo best = null;
        for (PathInfo info : paths) {
            if (!info.vpn) continue;
            if (best == null || (!best.validated && info.validated)) best = info;
        }
        return best;
    }

    /** Prefers a validated Wi-Fi, then validated cellular, then any non-VPN internet network. */
    public PathInfo direct() {
        PathInfo fallback = null;
        for (PathInfo info : paths) {
            if (!info.isDirectCandidate()) continue;
            if (info.validated && info.transports.toLowerCase(java.util.Locale.ROOT).contains("wifi")) {
                return info;
            }
            if (fallback == null && info.validated) fallback = info;
            if (fallback == null) fallback = info;
        }
        return fallback;
    }

    public PathInfo byLabel(String label) {
        for (PathInfo info : paths) if (info.label.equals(label)) return info;
        return null;
    }

    public boolean hasVpn() {
        return vpn() != null;
    }

    public boolean hasDirect() {
        return direct() != null;
    }

    /** One-line, honest description of where traffic would go right now. */
    public String summary() {
        if (!available) return "network state unavailable" + (reason.isEmpty() ? "" : " (" + reason + ")");
        PathInfo active = active();
        StringBuilder sb = new StringBuilder();
        sb.append(active == null ? "no active network" : active.describe());
        PathInfo vpn = vpn();
        PathInfo direct = direct();
        if (vpn != null && direct != null) {
            sb.append(" · VPN over ").append(direct.transports.toLowerCase(java.util.Locale.ROOT));
        } else if (vpn != null) {
            sb.append(" · VPN only (no direct candidate)");
        }
        return sb.toString();
    }
}
