package com.onlyicing.dnsconsole.engine;

/**
 * One independent IP-geolocation source. A source either returns a country code or
 * reports why it could not; it never guesses. Implementations may be swapped in tests
 * so the consistency logic can be exercised without the network.
 */
public interface GeoSource {

    /** Stable identifier shown in the UI and stored with the verdict. */
    String id();

    GeoAnswer lookup(String address);

    /** One lookup: a country code, or an explicit failure. */
    final class GeoAnswer {
        public final String source;
        public final String countryCode;
        public final String countryName;
        public final String detail;
        public final boolean ok;

        private GeoAnswer(String source, String countryCode, String countryName, String detail,
                          boolean ok) {
            this.source = source;
            this.countryCode = countryCode;
            this.countryName = countryName;
            this.detail = detail == null ? "" : detail;
            this.ok = ok;
        }

        public static GeoAnswer found(String source, String countryCode) {
            String code = countryCode == null ? "" : countryCode.trim().toUpperCase(java.util.Locale.ROOT);
            if (code.length() != 2) return unavailable(source, "source returned no country code");
            return new GeoAnswer(source, code, CountryCatalog.countryName(code), "", true);
        }

        public static GeoAnswer unavailable(String source, String detail) {
            return new GeoAnswer(source, null, null, detail, false);
        }
    }
}
