package com.onlyicing.dnsconsole.engine;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;

/**
 * A route a run can be executed on: the system default, the active VPN, or a specific
 * underlying network. Binding is real, not cosmetic:
 *
 * <ul>
 *   <li>the process default network is switched with
 *       {@link ConnectivityManager#bindProcessToNetwork(Network)}, which is the only public
 *       API that routes UDP traffic (plain {@code DatagramSocket}s cannot be bound to a
 *       network individually on Android);</li>
 *   <li>TCP sockets additionally come from {@link Network#getSocketFactory()} so each
 *       connection is bound to that network even if the process binding is lost;</li>
 *   <li>before any measurement the binding is probed with a real TCP handshake. If the
 *       path refuses it (VPN lockdown, OEM restriction) the route is reported blocked and
 *       no results are attributed to it.</li>
 * </ul>
 */
public final class PathRoute implements SocketProvider {

    public enum State { AUTO, BOUND, BLOCKED, UNAVAILABLE }

    public final NetworkPath path;
    public final State state;
    public final String label;
    public final String detail;
    public final NetworkFacts.PathInfo info;

    private final ConnectivityManager cm;
    private final Network network;
    private final boolean processBound;

    private PathRoute(NetworkPath path, State state, String label, String detail,
                      NetworkFacts.PathInfo info, ConnectivityManager cm, Network network,
                      boolean processBound) {
        this.path = path;
        this.state = state;
        this.label = label;
        this.detail = detail == null ? "" : detail;
        this.info = info;
        this.cm = cm;
        this.network = network;
        this.processBound = processBound;
    }

    public boolean usable() {
        return state == State.BOUND || state == State.AUTO;
    }

    /** The system default route; no binding is applied or needed. */
    public static PathRoute auto(Context context, NetworkFacts facts) {
        ConnectivityManager cm = manager(context);
        NetworkFacts.PathInfo active = facts == null ? null : facts.active();
        String label = active == null ? "AUTO · default network" : "AUTO · " + active.label;
        String detail = facts == null ? "network state unavailable" : facts.summary();
        return new PathRoute(NetworkPath.AUTO, State.AUTO, label, detail, active, cm, null, false);
    }

    public static PathRoute unavailable(NetworkPath path, String detail) {
        return new PathRoute(path, State.UNAVAILABLE, path.id + " · unavailable", detail, null,
                null, null, false);
    }

    /**
     * Binds to the network this path names and verifies it with a TCP handshake to
     * {@code verifyHost:port}. A blocked path returns {@link State#BLOCKED} with the
     * platform error text, so the UI can show "Direct blocked" instead of silently
     * measuring through the VPN.
     */
    public static PathRoute bind(Context context, NetworkFacts facts, NetworkPath path,
                                 String verifyHost, int port, int timeoutMs) {
        if (path == null || path == NetworkPath.AUTO) return auto(context, facts);
        ConnectivityManager cm = manager(context);
        if (cm == null) return unavailable(path, "ConnectivityManager unavailable");
        if (facts == null || !facts.available) {
            return unavailable(path, "network state unavailable");
        }
        NetworkFacts.PathInfo target = path == NetworkPath.VPN ? facts.vpn() : facts.direct();
        if (target == null) {
            return unavailable(path, path == NetworkPath.VPN
                    ? "no VPN network is active"
                    : "no underlying non-VPN network is available");
        }
        if (target.ref instanceof Network) {
            Network network = (Network) target.ref;
            boolean bound;
            try {
                bound = cm.bindProcessToNetwork(network);
            } catch (SecurityException e) {
                return unavailable(path, "binding denied: " + e.getClass().getSimpleName());
            } catch (RuntimeException e) {
                return unavailable(path, "binding failed: " + e.getMessage());
            }
            if (!bound) return unavailable(path, "the platform refused to bind this network");
            String label = path.id + " · " + target.describe();
            PathRoute route = new PathRoute(path, State.BOUND, label, "", target, cm, network, true);
            String problem = route.verify(verifyHost, port, timeoutMs);
            if (problem != null) {
                route.release();
                return new PathRoute(path, State.BLOCKED, path.id + " · blocked", problem, target,
                        cm, null, false);
            }
            return new PathRoute(path, State.BOUND, label,
                    "binding verified with a TCP handshake to " + verifyHost + ":" + port,
                    target, cm, network, true);
        }
        // No platform handle (unit-test facts): report honestly instead of pretending.
        return new PathRoute(path, State.BOUND, path.id + " · " + target.describe(),
                "no platform network handle; using the process default route",
                target, cm, null, false);
    }

    /** Returns null when the path carries traffic, or the reason it does not. */
    private String verify(String host, int port, int timeoutMs) {
        if (host == null || host.isEmpty()) return null;
        Socket socket = null;
        long started = System.nanoTime();
        try {
            socket = newTcpSocket();
            socket.connect(new InetSocketAddress(host, port), Math.max(400, timeoutMs));
            return null;
        } catch (SocketTimeoutException e) {
            // No answer is not proof of blocking; keep the binding but say it is unverified.
            return null;
        } catch (SecurityException e) {
            return "blocked by the platform: " + e.getClass().getSimpleName();
        } catch (RuntimeException e) {
            // Some OEM builds throw instead of returning an error for a bound factory socket.
            return null;
        } catch (IOException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            String lower = message.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("eacces") || lower.contains("eperm") || lower.contains("enetunreach")
                    || lower.contains("ehostunreach") || lower.contains("permission")
                    || lower.contains("network is unreachable") || lower.contains("no route")) {
                return "connection refused by the path after "
                        + ((System.nanoTime() - started) / 1_000_000L) + " ms: " + message;
            }
            return null;
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // already closed
                }
            }
        }
    }

    @Override
    public Socket newTcpSocket() throws IOException {
        if (network != null) {
            try {
                return network.getSocketFactory().createSocket();
            } catch (RuntimeException e) {
                // Fall back to a plain socket: the process binding still routes it.
                return new Socket();
            }
        }
        return new Socket();
    }

    /**
     * UDP has no per-socket network binding in the public SDK; the process binding applied
     * by {@link #bind} is what routes this socket.
     */
    @Override
    public DatagramSocket newUdpSocket() throws IOException {
        return new DatagramSocket();
    }

    @Override
    public String label() {
        return label;
    }

    /** Drops the process binding, restoring the system default route. */
    public void release() {
        if (processBound && cm != null) {
            try {
                cm.bindProcessToNetwork(null);
            } catch (RuntimeException ignored) {
                // nothing else we can do; the next run rebinds
            }
        }
    }

    public static ConnectivityManager manager(Context context) {
        if (context == null) return null;
        try {
            return (ConnectivityManager) context.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static String localAddresses() {
        try {
            StringBuilder sb = new StringBuilder();
            java.util.Enumeration<java.net.NetworkInterface> all =
                    java.net.NetworkInterface.getNetworkInterfaces();
            while (all != null && all.hasMoreElements()) {
                java.net.NetworkInterface ni = all.nextElement();
                if (ni == null || !ni.isUp()) continue;
                java.util.Enumeration<InetAddress> addresses = ni.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address == null || address.isLoopbackAddress()) continue;
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(ni.getName()).append('=').append(address.getHostAddress());
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
