package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A service the user can benchmark: a name plus the real hostnames behind it. */
public final class TargetService {

    public final String key;
    public final String name;
    /** "web", "game" or "custom". */
    public final String category;
    public final List<String> hosts;
    public final int port;

    public TargetService(String key, String name, String category, List<String> hosts, int port) {
        this.key = key;
        this.name = name;
        this.category = category;
        this.hosts = Collections.unmodifiableList(new ArrayList<>(hosts));
        this.port = port;
    }

    public String primaryHost() {
        return hosts.isEmpty() ? "" : hosts.get(0);
    }

    public String hostsLabel() {
        StringBuilder sb = new StringBuilder();
        for (String h : hosts) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(h);
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return name;
    }
}
