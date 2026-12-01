package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The built-in seed directory used by DNS discovery.
 *
 * <p>It is deliberately small and documented: each entry is a public resolver whose
 * <em>operator's</em> country is known, plus a global anycast group whose country is
 * genuinely ambiguous (anycast answers from many countries) and is therefore left for
 * {@link CountryDetector} to measure rather than asserted here. It is not a GeoIP
 * database; ranges and manual lists extend it at runtime.</p>
 */
public final class CountryCatalog {

    /** Group key for anycast resolvers whose country must be detected, not assumed. */
    public static final String GLOBAL = "GLOBAL";

    public static final class Seed {
        public final String name;
        public final String address;
        public final String provider;
        /** ISO 3166-1 alpha-2 of the operator, or null for the anycast group. */
        public final String country;

        Seed(String name, String address, String provider, String country) {
            this.name = name;
            this.address = address;
            this.provider = provider;
            this.country = country;
        }

        public String group() {
            return country == null ? GLOBAL : country;
        }

        public Resolver toResolver() {
            Resolver resolver = new Resolver(name, address, provider, false);
            if (country != null) resolver.applyCountry(country,
                    countryName(country), "documented");
            return resolver;
        }
    }

    private static final List<Seed> SEEDS = build();

    private CountryCatalog() {}

    public static List<Seed> seeds() {
        return SEEDS;
    }

    public static String countryName(String code) {
        if (code == null || code.trim().isEmpty()) return "Unknown";
        String clean = code.trim().toUpperCase(Locale.ROOT);
        if (GLOBAL.equals(clean)) return "Global anycast";
        try {
            String name = new Locale("", clean).getDisplayCountry(Locale.ENGLISH);
            return name == null || name.trim().isEmpty() || name.equalsIgnoreCase(clean)
                    ? clean : name;
        } catch (Exception e) {
            return clean;
        }
    }

    /** Country groups that have at least one documented seed, plus the anycast group. */
    public static List<String> groups() {
        Set<String> out = new LinkedHashSet<>();
        out.add(GLOBAL);
        for (Seed seed : SEEDS) out.add(seed.group());
        List<String> list = new ArrayList<>(out);
        Collections.sort(list, (a, b) -> {
            if (GLOBAL.equals(a)) return -1;
            if (GLOBAL.equals(b)) return 1;
            return countryName(a).compareToIgnoreCase(countryName(b));
        });
        return list;
    }

    public static List<Seed> forGroups(Set<String> groups) {
        if (groups == null || groups.isEmpty()) return new ArrayList<>(SEEDS);
        List<Seed> out = new ArrayList<>();
        for (Seed seed : SEEDS) {
            if (groups.contains(seed.group())) out.add(seed);
        }
        return out;
    }

    public static int seedsIn(String group) {
        int count = 0;
        for (Seed seed : SEEDS) {
            if (seed.group().equalsIgnoreCase(group)) count++;
        }
        return count;
    }

    private static List<Seed> build() {
        List<Seed> out = new ArrayList<>();
        // Global anycast: operator is documented, serving country is not.
        out.add(new Seed("Cloudflare", "1.1.1.1", "Cloudflare", null));
        out.add(new Seed("Cloudflare Alt", "1.0.0.1", "Cloudflare", null));
        out.add(new Seed("Cloudflare v6", "2606:4700:4700::1111", "Cloudflare", null));
        out.add(new Seed("Google", "8.8.8.8", "Google", null));
        out.add(new Seed("Google Alt", "8.8.4.4", "Google", null));
        out.add(new Seed("Google v6", "2001:4860:4860::8888", "Google", null));
        out.add(new Seed("Quad9", "9.9.9.9", "Quad9", null));
        out.add(new Seed("Quad9 Alt", "149.112.112.112", "Quad9", null));
        out.add(new Seed("Quad9 v6", "2620:fe::fe", "Quad9", null));
        out.add(new Seed("OpenDNS", "208.67.222.222", "Cisco", null));
        out.add(new Seed("OpenDNS Alt", "208.67.220.220", "Cisco", null));
        out.add(new Seed("AdGuard", "94.140.14.14", "AdGuard", null));
        out.add(new Seed("AdGuard Alt", "94.140.15.15", "AdGuard", null));
        out.add(new Seed("AdGuard v6", "2a10:50c0::ad1:ff", "AdGuard", null));
        out.add(new Seed("NextDNS", "45.90.28.0", "NextDNS", null));
        out.add(new Seed("NextDNS Alt", "45.90.30.0", "NextDNS", null));
        out.add(new Seed("DNS0.eu", "193.110.81.0", "DNS0", null));
        out.add(new Seed("DNS0.eu Alt", "185.253.5.0", "DNS0", null));
        out.add(new Seed("DNS.SB", "185.222.222.222", "DNS.SB", null));
        out.add(new Seed("DNS.SB Alt", "45.11.45.11", "DNS.SB", null));

        out.add(new Seed("Verisign", "64.6.64.6", "Verisign", "US"));
        out.add(new Seed("Verisign Alt", "64.6.65.6", "Verisign", "US"));
        out.add(new Seed("Comcast", "75.75.75.75", "Comcast", "US"));

        out.add(new Seed("Quad9 CH", "9.9.9.10", "Quad9", "CH"));
        out.add(new Seed("Digitale Gesellschaft", "185.95.218.42", "Digitale Gesellschaft", "CH"));
        out.add(new Seed("Digitale Gesellschaft Alt", "185.95.218.43", "Digitale Gesellschaft", "CH"));

        out.add(new Seed("FDN", "80.67.169.12", "FDN", "FR"));
        out.add(new Seed("FDN Alt", "80.67.169.40", "FDN", "FR"));
        out.add(new Seed("FDN v6", "2001:910:800::12", "FDN", "FR"));

        out.add(new Seed("Digitalcourage", "46.182.19.48", "Digitalcourage", "DE"));
        out.add(new Seed("dnsforge.de", "176.9.93.198", "dnsforge.de", "DE"));
        out.add(new Seed("dnsforge.de Alt", "176.9.1.114", "dnsforge.de", "DE"));

        out.add(new Seed("NIC.br", "200.160.2.3", "NIC.br", "BR"));
        out.add(new Seed("NIC.br Alt", "200.189.40.8", "NIC.br", "BR"));
        out.add(new Seed("NIC.br v6", "2001:12f8::2:3", "NIC.br", "BR"));

        out.add(new Seed("Quad101", "101.101.101.101", "TWNIC", "TW"));
        out.add(new Seed("Quad101 Alt", "101.102.103.104", "TWNIC", "TW"));
        out.add(new Seed("HiNet", "168.95.1.1", "HiNet", "TW"));
        out.add(new Seed("HiNet Alt", "168.95.192.1", "HiNet", "TW"));

        out.add(new Seed("Yandex", "77.88.8.8", "Yandex", "RU"));
        out.add(new Seed("Yandex Alt", "77.88.8.1", "Yandex", "RU"));

        out.add(new Seed("AliDNS", "223.5.5.5", "Alibaba", "CN"));
        out.add(new Seed("AliDNS Alt", "223.6.6.6", "Alibaba", "CN"));
        out.add(new Seed("DNSPod", "119.29.29.29", "Tencent", "CN"));
        out.add(new Seed("114DNS", "114.114.114.114", "114DNS", "CN"));
        out.add(new Seed("114DNS Alt", "114.114.115.115", "114DNS", "CN"));

        out.add(new Seed("KT DNS", "168.126.63.1", "KT", "KR"));
        out.add(new Seed("KT DNS Alt", "168.126.63.2", "KT", "KR"));

        out.add(new Seed("VNPT", "203.162.4.190", "VNPT", "VN"));
        out.add(new Seed("VNPT Alt", "203.162.4.191", "VNPT", "VN"));

        out.add(new Seed("TTNet", "195.175.39.49", "Turk Telekom", "TR"));
        out.add(new Seed("TTNet Alt", "195.175.39.39", "Turk Telekom", "TR"));

        out.add(new Seed("Shecan", "178.22.122.100", "Shecan", "IR"));
        out.add(new Seed("Shecan Alt", "185.51.200.2", "Shecan", "IR"));

        out.add(new Seed("HKBN", "203.80.96.10", "HKBN", "HK"));

        out.add(new Seed("SingNet", "165.21.83.88", "SingTel", "SG"));
        out.add(new Seed("SingNet Alt", "165.21.100.88", "SingTel", "SG"));

        out.add(new Seed("Telstra", "139.130.4.5", "Telstra", "AU"));

        out.add(new Seed("Mullvad", "194.242.2.2", "Mullvad", "SE"));
        out.add(new Seed("Mullvad Alt", "194.242.2.3", "Mullvad", "SE"));

        out.add(new Seed("Control D", "76.76.2.0", "Control D", "CA"));
        out.add(new Seed("Control D Alt", "76.76.10.0", "Control D", "CA"));
        return out;
    }
}
