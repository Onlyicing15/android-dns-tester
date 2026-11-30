package com.onlyicing.dnsconsole.ui;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/** Read-only snapshot of the DNS servers the phone is actually using. */
public final class SystemDns {

    private SystemDns() {}

    public static List<String> servers(Context context) {
        List<String> out = new ArrayList<>();
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return out;
            Network active = cm.getActiveNetwork();
            if (active == null) return out;
            LinkProperties properties = cm.getLinkProperties(active);
            if (properties == null) return out;
            for (InetAddress address : properties.getDnsServers()) {
                String host = address.getHostAddress();
                if (host != null && !host.isEmpty() && !out.contains(host)) out.add(host);
            }
        } catch (Exception ignored) {
            // No permission or no network: the panel simply has no system row.
        }
        return out;
    }
}
