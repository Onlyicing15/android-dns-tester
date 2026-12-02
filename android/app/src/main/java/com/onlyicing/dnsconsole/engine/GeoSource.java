package com.onlyicing.dnsconsole.engine;

/**
 * One independent IP-geolocation source. A source either returns a country code or
 * reports why it could not, with a {@link Kind} so the caller can tell a timeout from an
 * HTTP error, a parsing failure or an address that cannot be geolocated at all.
 *
 * <p>A source never guesses. Implementations may be swapped in tests so the consistency
 * logic can be exercised without the network.</p>
 */
public interface GeoSource {

    /** Why a lookup produced no country. */
    enum Kind {
        /** A usable two-letter country code came back. */
        OK,
        /** The provider did not answer inside the lookup budget. */
        TIMEOUT,
        /** The provider answered with a non-2xx status or rejected the request. */
        HTTP,
        /** The response could not be parsed as the expected JSON. */
        PARSE,
        /** The response parsed but carried no usable country field. */
        NO_COUNTRY,
        /** Private, loopback, link-local, CGNAT or multicast: no public country exists. */
        PRIVATE,
        /** Cancelled by the user before the lookup completed. */
        CANCELLED,
        /** A network or runtime failure (connection reset, DNS of the provider, ...). */
        ERROR,
        /** Not attempted because the per-resolver budget was already spent. */
        SKIPPED
    }

    /** Stable identifier shown in the UI and stored with the verdict. */
    String id();

    GeoAnswer lookup(String address);

    /** One lookup: a country code, or an explicit failure with its kind. */
    final class GeoAnswer {
        public final String source;
        public final String countryCode;
        public final String countryName;
        public final String detail;
        public final boolean ok;
        public final Kind kind;

        private GeoAnswer(String source, String countryCode, String countryName, String detail,
                          boolean ok, Kind kind) {
            this.source = source;
            this.countryCode = countryCode;
            this.countryName = countryName;
            this.detail = detail == null ? "" : detail;
            this.ok = ok;
            this.kind = kind == null ? (ok ? Kind.OK : Kind.ERROR) : kind;
        }

        public static GeoAnswer found(String source, String countryCode) {
            String code = countryCode == null ? "" : countryCode.trim().toUpperCase(java.util.Locale.ROOT);
            if (code.length() != 2) return unavailable(source, Kind.NO_COUNTRY,
                    "source returned no country code");
            return new GeoAnswer(source, code, CountryCatalog.countryName(code), "", true, Kind.OK);
        }

        /** Failure with the default {@link Kind#ERROR} (kept for existing callers/tests). */
        public static GeoAnswer unavailable(String source, String detail) {
            return unavailable(source, Kind.ERROR, detail);
        }

        public static GeoAnswer unavailable(String source, Kind kind, String detail) {
            return new GeoAnswer(source, null, null, detail, false, kind);
        }
    }
}
