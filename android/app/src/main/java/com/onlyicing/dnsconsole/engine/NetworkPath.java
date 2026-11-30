package com.onlyicing.dnsconsole.engine;

/** How a test run should be routed: the Android default, the VPN, or an underlying network. */
public enum NetworkPath {

    AUTO("AUTO", "Android default network"),
    VPN("VPN", "active VPN route"),
    DIRECT("DIRECT", "underlying non-VPN network"),
    COMPARE("COMPARE", "VPN and Direct, one after the other");

    public final String id;
    public final String description;

    NetworkPath(String id, String description) {
        this.id = id;
        this.description = description;
    }

    public static NetworkPath fromId(String value) {
        if (value != null) {
            for (NetworkPath path : values()) {
                if (path.id.equalsIgnoreCase(value.trim())) return path;
            }
        }
        return AUTO;
    }

    /** COMPARE is not a route itself; it expands into VPN followed by DIRECT. */
    public boolean isRoute() {
        return this != COMPARE;
    }
}
