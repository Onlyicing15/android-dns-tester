package com.onlyicing.dnsconsole.engine;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the device's networks with public ConnectivityManager APIs only.
 *
 * <p>Every value is read, never guessed: a network is a VPN because it carries
 * {@code TRANSPORT_VPN}, an interface MTU is reported only when the platform returns one,
 * and a failed read becomes an explicit "unavailable" reason rather than a plausible
 * looking default.</p>
 */
public final class NetworkScanner {

    private NetworkScanner() {
    }

    public static NetworkFacts scan(Context context) {
        if (context == null) return NetworkFacts.unavailable("no context");
        ConnectivityManager cm;
        try {
            cm = (ConnectivityManager) context.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
        } catch (RuntimeException e) {
            return NetworkFacts.unavailable("ConnectivityManager unavailable: " + e.getClass().getSimpleName());
        }
        if (cm == null) return NetworkFacts.unavailable("ConnectivityManager unavailable");
        try {
            Network active = cm.getActiveNetwork();
            Network[] all = cm.getAllNetworks();
            List<NetworkFacts.PathInfo> out = new ArrayList<>();
            if (all != null) {
                for (Network network : all) {
                    if (network == null) continue;
                    NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                    LinkProperties link = cm.getLinkProperties(network);
                    if (caps == null) continue;
                    boolean vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                            || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN);
                    boolean internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
                    boolean validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                    String transports = transportsOf(caps);
                    String iface = link == null ? null : link.getInterfaceName();
                    int mtu = link == null ? 0 : link.getMtu();
                    String source = mtu > 0 ? "LinkProperties" : "";
                    if (mtu <= 0 && iface != null) {
                        mtu = interfaceMtu(iface);
                        source = mtu > 0 ? "NetworkInterface" : "";
                    }
                    boolean metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
                    String label = (vpn ? "VPN" : transports.isEmpty() ? "network" : transports)
                            + (iface == null || iface.isEmpty() ? "" : " · " + iface);
                    out.add(new NetworkFacts.PathInfo(network, label, transports, iface, vpn,
                            internet, validated, active != null && active.equals(network), metered,
                            mtu, source));
                }
            }
            return NetworkFacts.of(out);
        } catch (SecurityException e) {
            return NetworkFacts.unavailable("ACCESS_NETWORK_STATE denied");
        } catch (RuntimeException e) {
            return NetworkFacts.unavailable(e.getClass().getSimpleName());
        }
    }

    static String transportsOf(NetworkCapabilities caps) {
        StringBuilder sb = new StringBuilder();
        append(sb, caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI), "wifi");
        append(sb, caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR), "cellular");
        append(sb, caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET), "ethernet");
        append(sb, caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH), "bluetooth");
        append(sb, caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN), "vpn");
        return sb.toString();
    }

    private static void append(StringBuilder sb, boolean present, String name) {
        if (!present) return;
        if (sb.length() > 0) sb.append('+');
        sb.append(name);
    }

    /** Interface MTU as the kernel reports it, or 0 when it cannot be read. */
    static int interfaceMtu(String iface) {
        if (iface == null || iface.isEmpty()) return 0;
        try {
            NetworkInterface networkInterface = NetworkInterface.getByName(iface);
            if (networkInterface == null) return 0;
            int mtu = networkInterface.getMTU();
            return mtu > 0 ? mtu : 0;
        } catch (Exception e) {
            return 0;
        }
    }
}
