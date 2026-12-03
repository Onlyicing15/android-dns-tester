package com.onlyicing.dnsconsole.ui;

import com.onlyicing.dnsconsole.R;
import com.onlyicing.dnsconsole.engine.CountryCatalog;
import com.onlyicing.dnsconsole.engine.CountryExpiry;
import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.Resolver;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Code → bundled flag drawable, plus the text and accessibility wording for every state.
 *
 * <p>Assets are flat {@code VectorDrawable}s shipped in {@code res/drawable/flag_<cc>.xml};
 * there is no emoji, no font dependency and no runtime download. An unknown code resolves
 * to {@code null}, which the UI renders as the neutral code chip — never a guessed image.</p>
 */
public final class CountryFlags {

    /** Every code that has a bundled asset, alphabetical. */
    public static final String[] CODES = {
            "AE", "AR", "AT", "AU", "BE", "BG", "BR", "CA", "CH", "CL",
            "CN", "CO", "DE", "DK", "EE", "ES", "FI", "FR", "GB", "HK",
            "HU", "ID", "IE", "IL", "IN", "IR", "IS", "IT", "JP", "KR",
            "LT", "LV", "MX", "NL", "NO", "NZ", "PE", "PK", "PL", "RO",
            "RU", "SE", "SG", "TH", "TR", "TW", "UA", "US", "VN", "ZA"
    };

    private static final int[] DRAWABLES = {
            R.drawable.flag_ae, R.drawable.flag_ar, R.drawable.flag_at, R.drawable.flag_au,
            R.drawable.flag_be, R.drawable.flag_bg, R.drawable.flag_br, R.drawable.flag_ca,
            R.drawable.flag_ch, R.drawable.flag_cl, R.drawable.flag_cn, R.drawable.flag_co,
            R.drawable.flag_de, R.drawable.flag_dk, R.drawable.flag_ee, R.drawable.flag_es,
            R.drawable.flag_fi, R.drawable.flag_fr, R.drawable.flag_gb, R.drawable.flag_hk,
            R.drawable.flag_hu, R.drawable.flag_id, R.drawable.flag_ie, R.drawable.flag_il,
            R.drawable.flag_in, R.drawable.flag_ir, R.drawable.flag_is, R.drawable.flag_it,
            R.drawable.flag_jp, R.drawable.flag_kr, R.drawable.flag_lt, R.drawable.flag_lv,
            R.drawable.flag_mx, R.drawable.flag_nl, R.drawable.flag_no, R.drawable.flag_nz,
            R.drawable.flag_pe, R.drawable.flag_pk, R.drawable.flag_pl, R.drawable.flag_ro,
            R.drawable.flag_ru, R.drawable.flag_se, R.drawable.flag_sg, R.drawable.flag_th,
            R.drawable.flag_tr, R.drawable.flag_tw, R.drawable.flag_ua, R.drawable.flag_us,
            R.drawable.flag_vn, R.drawable.flag_za
    };

    private static final Map<String, Integer> BY_CODE = build();

    private CountryFlags() {
    }

    private static Map<String, Integer> build() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < CODES.length && i < DRAWABLES.length; i++) {
            out.put(CODES[i], DRAWABLES[i]);
        }
        return out;
    }

    public static boolean has(String code) {
        return code != null && BY_CODE.containsKey(normalize(code));
    }

    /** The bundled drawable for a code, or null when no honest asset exists. */
    public static Integer of(String code) {
        return code == null ? null : BY_CODE.get(normalize(code));
    }

    public static String nameOf(String code) {
        return CountryCatalog.countryName(code);
    }

    private static String normalize(String code) {
        return code.trim().toUpperCase(Locale.ROOT);
    }

    /** Visible state text for a row: the code keeps its confidence unless the state wins. */
    public static String text(CountryVerdict.Status status, String code, String confidence) {
        if (status == null) return "unknown";
        switch (status) {
            case DISPUTED:
                return "disputed";
            case FAILED:
                return "country unavailable";
            case PRIVATE:
                return "private";
            case STALE:
                return code == null ? "unknown" : normalize(code) + " · stale";
            case FRESH:
                if (code == null) return "unknown";
                String clean = confidence == null ? "" : confidence.trim();
                return clean.isEmpty() ? normalize(code) : normalize(code) + " · " + clean;
            default:
                return "unknown";
        }
    }

    /** Visible state text for a resolver, read from its applied state. */
    public static String text(Resolver resolver) {
        if (resolver == null) return "unknown";
        return text(statusOf(resolver), resolver.countryCode, resolver.countryConfidence);
    }

    public static CountryVerdict.Status statusOf(Resolver resolver) {
        if (resolver == null || resolver.countryStatus == null || resolver.countryStatus.isEmpty()) {
            return CountryVerdict.Status.UNKNOWN;
        }
        try {
            return CountryVerdict.Status.valueOf(resolver.countryStatus);
        } catch (IllegalArgumentException e) {
            return CountryVerdict.Status.UNKNOWN;
        }
    }

    /**
     * The accessibility description for the flag/state, exactly as specified per state.
     * {@code lastChecked} is ignored for states that never display a country.
     */
    public static String describe(CountryVerdict.Status status, String code, String name,
                                  String confidence, long lastChecked, long now) {
        String country = name == null || name.trim().isEmpty()
                ? CountryCatalog.countryName(code) : name.trim();
        String label = code == null ? "" : normalize(code);
        if (status == null) status = CountryVerdict.Status.UNKNOWN;
        switch (status) {
            case FRESH: {
                String conf = confidence == null || confidence.trim().isEmpty()
                        ? "" : confidence.trim();
                return conf.isEmpty() ? country + ", " + label + " confidence unknown"
                        : country + ", " + label + ", " + conf + " confidence";
            }
            case STALE: {
                long age = Math.max(0L, now - lastChecked);
                long days = age / (24L * 60L * 60L * 1000L);
                String when = days >= 1
                        ? "last checked " + days + (days == 1 ? " day" : " days") + " ago"
                        : "last checked recently";
                return country + ", " + label + ", stale, " + when;
            }
            case DISPUTED:
                return "Country disputed, sources disagree";
            case FAILED:
                return "Country lookup failed";
            case PRIVATE:
                return "Private address, no country";
            default:
                return "Country unknown";
        }
    }
}
