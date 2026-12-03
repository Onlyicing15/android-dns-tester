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
    /** CountryVerdict.Status name for the stored record, or "" when never checked. */
    public volatile String countryStatus = "";
    /** Region, only when a source actually returned one. */
    public volatile String countryRegion;
    /** When the applied record was last checked (0 when unknown). */
    public volatile long countryCheckedAt;

    public static final String STATUS_FRESH = "FRESH";
    public static final String STATUS_STALE = "STALE";
    public static final String STATUS_DISPUTED = "DISPUTED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_UNKNOWN = "UNKNOWN";
    public static final String STATUS_PRIVATE = "PRIVATE";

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
        this.countryStatus = this.countryCode == null ? STATUS_UNKNOWN : STATUS_FRESH;
        this.countryRegion = null;
    }

    /**
     * Applies a stored verdict's display state. Only FRESH and STALE may carry a code; a
     * stale record keeps its last known flag but is labelled stale by the row.
     */
    public void applyCountryState(String code, String name, String confidence, String status,
                                  String region) {
        String cleanStatus = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        String clean = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        boolean displayable = STATUS_FRESH.equals(cleanStatus) || STATUS_STALE.equals(cleanStatus);
        this.countryCode = !displayable || clean.isEmpty() ? null : clean;
        this.countryName = displayable ? name : null;
        if (STATUS_STALE.equals(cleanStatus)) {
            this.countryConfidence = "stale";
        } else {
            this.countryConfidence = displayable && confidence != null ? confidence : "";
        }
        this.countryStatus = cleanStatus;
        this.countryRegion = region;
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

    public boolean countryIsStale() {
        return STATUS_STALE.equals(countryStatus);
    }

    public boolean countryIsDisputed() {
        return STATUS_DISPUTED.equals(countryStatus);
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
