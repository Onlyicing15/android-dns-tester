package com.onlyicing.dnsconsole.engine;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.json.JSONObject;

/**
 * One real IP-geolocation lookup over HTTPS. Three independent providers are used so a
 * single provider's outage, rate limit or stale database cannot become the app's answer.
 *
 * <p>No API key is required for the endpoints used here, and nothing about the device or
 * the user is sent — only the IP address being classified. Failures are reported, never
 * guessed.</p>
 */
public final class HttpGeoSource implements GeoSource {

    private static final int CONNECT_TIMEOUT_MS = 3500;
    private static final int READ_TIMEOUT_MS = 6000;
    private static final int MAX_BYTES = 64 * 1024;

    private final String id;
    private final String urlTemplate;
    private final String key;

    private HttpGeoSource(String id, String urlTemplate, String key) {
        this.id = id;
        this.urlTemplate = urlTemplate;
        this.key = key;
    }

    public static GeoSource ipWhoIs() {
        return new HttpGeoSource("ipwho.is", "https://ipwho.is/%s", "country_code");
    }

    public static GeoSource ipApiCo() {
        return new HttpGeoSource("ipapi.co", "https://ipapi.co/%s/json/", "country_code");
    }

    /** RDAP registration data: the registered country of the address block. */
    public static GeoSource rdap() {
        return new HttpGeoSource("rdap.org", "https://rdap.org/ip/%s", "country");
    }

    public static java.util.List<GeoSource> defaults() {
        java.util.List<GeoSource> out = new java.util.ArrayList<>();
        out.add(ipWhoIs());
        out.add(ipApiCo());
        out.add(rdap());
        return out;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public GeoAnswer lookup(String address) {
        String ip = IpRange.normalizeAddress(address);
        if (ip == null) return GeoAnswer.unavailable(id, "not an IP literal");
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(String.format(Locale.US, urlTemplate, ip))
                    .openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "Pinglens/2.3 (Android; DNS discovery)");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                return GeoAnswer.unavailable(id, "HTTP " + code);
            }
            String body = readAll(connection.getInputStream());
            if (body == null || body.trim().isEmpty()) return GeoAnswer.unavailable(id, "empty response");
            if (body.length() > MAX_BYTES) return GeoAnswer.unavailable(id, "response too large");
            JSONObject json = new JSONObject(body);
            if (json.optBoolean("error", false) || "false".equals(json.optString("success", "true"))) {
                return GeoAnswer.unavailable(id, "provider returned an error");
            }
            String country = json.optString(key, "").trim();
            if (country.isEmpty()) return GeoAnswer.unavailable(id, "no country in response");
            return GeoAnswer.found(id, country);
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return GeoAnswer.unavailable(id, message);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        int total = 0;
        while ((read = in.read(chunk)) != -1) {
            total += read;
            if (total > MAX_BYTES) break;
            out.write(chunk, 0, read);
        }
        in.close();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
