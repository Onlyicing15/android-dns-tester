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

    /** Detected or documented ISO country code; null when no reliable result exists. */
    public volatile String countryCode;
    public volatile String countryName;
    /** "high", "medium", "low", "documented" or "" when nothing was detected. */
    public volatile String countryConfidence = "";

    public Resolver(String name, String address, String provider, boolean system) {
        this.name = name;
        this.address = address;
        this.provider = provider;
        this.system = system;
    }

    public void applyCountry(String code, String name, String confidence) {
        String clean = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        this.countryCode = clean.isEmpty() ? null : clean;
        this.countryName = name;
        this.countryConfidence = confidence == null ? "" : confidence;
    }

    public boolean hasCountry() {
        return countryCode != null && !countryCode.isEmpty();
    }

    public String countryLabel() {
        if (!hasCountry()) return "unknown";
        String label = countryCode;
        if (countryConfidence != null && !countryConfidence.isEmpty()) label += " · " + countryConfidence;
        return label;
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
