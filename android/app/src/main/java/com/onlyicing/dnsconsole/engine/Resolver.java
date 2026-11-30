package com.onlyicing.dnsconsole.engine;

import java.util.Locale;

/** A DNS resolver the benchmark can query directly. */
public final class Resolver {

    public final String name;
    /** IPv4/IPv6 literal, or a hostname resolved once through the system resolver. */
    public final String address;
    public final String provider;
    /** True for the row that mirrors the phone's current system DNS servers. */
    public final boolean system;

    public Resolver(String name, String address, String provider, boolean system) {
        this.name = name;
        this.address = address;
        this.provider = provider;
        this.system = system;
    }

    public String key() {
        return address == null ? "" : address.trim().toLowerCase(Locale.ROOT);
    }

    public boolean isSystem() {
        return system;
    }

    @Override
    public String toString() {
        return name + " (" + address + ")";
    }
}
