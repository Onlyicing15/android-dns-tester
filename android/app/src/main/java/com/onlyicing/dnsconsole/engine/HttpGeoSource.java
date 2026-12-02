package com.onlyicing.dnsconsole.engine;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * One real IP-geolocation lookup over HTTPS. Three independent providers are used so a
 * single provider's outage, rate limit or stale database cannot become the app's answer.
 *
 * <p>No API key is required for the endpoints used here, and nothing about the device or
 * the user is sent — only the IP address being classified. Failures are classified (see
 * {@link GeoSource.Kind}) and reported, never guessed.</p>
 *
 * <p>Every connection is registered so {@link #abortPending()} can close it immediately:
 * a stop must not wait for a socket timeout. Private, loopback, link-local, CGNAT and
 * multicast addresses are rejected before any request is made, because no provider can
 * return a country for them and a real device often has one as its system resolver.</p>
 */
public final class HttpGeoSource implements GeoSource {

    private static final int CONNECT_TIMEOUT_MS = 2500;
    private static final int READ_TIMEOUT_MS = 3500;
    /** Worst case one lookup can occupy a thread. */
    public static final long LOOKUP_WORST_CASE_MS = CONNECT_TIMEOUT_MS + READ_TIMEOUT_MS;
    private static final int MAX_BYTES = 64 * 1024;

    private static final Set<HttpURLConnection> OPEN =
            Collections.newSetFromMap(new ConcurrentHashMap<HttpURLConnection, Boolean>());
    private static volatile boolean aborted;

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

    /** Closes every in-flight lookup and refuses new ones until {@link #resetAbort()}. */
    public static void abortPending() {
        aborted = true;
        for (HttpURLConnection connection : OPEN) {
            try {
                connection.disconnect();
            } catch (RuntimeException ignored) {
                // the connection is already gone
            }
        }
        OPEN.clear();
    }

    public static void resetAbort() {
        aborted = false;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public GeoAnswer lookup(String address) {
        String ip = IpRange.normalizeAddress(address);
        if (ip == null) return GeoAnswer.unavailable(id, Kind.NO_COUNTRY, "not an IP literal");
        if (aborted) return GeoAnswer.unavailable(id, Kind.CANCELLED, "detection cancelled");
        if (isNonPublic(ip)) {
            return GeoAnswer.unavailable(id, Kind.PRIVATE,
                    "private, loopback or reserved address");
        }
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
            OPEN.add(connection);
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                return GeoAnswer.unavailable(id, Kind.HTTP, "HTTP " + code);
            }
            String body = readAll(connection.getInputStream());
            if (aborted) return GeoAnswer.unavailable(id, Kind.CANCELLED, "detection cancelled");
            if (body == null || body.trim().isEmpty()) {
                return GeoAnswer.unavailable(id, Kind.PARSE, "empty response");
            }
            if (body.length() > MAX_BYTES) {
                return GeoAnswer.unavailable(id, Kind.PARSE, "response too large");
            }
            JSONObject json;
            try {
                json = new JSONObject(body);
            } catch (JSONException e) {
                return GeoAnswer.unavailable(id, Kind.PARSE, "not JSON: " + shortReason(e));
            }
            if (json.optBoolean("error", false) || "false".equals(json.optString("success", "true"))) {
                String reason = json.optString("reason", json.optString("message", ""));
                return GeoAnswer.unavailable(id, Kind.HTTP,
                        "provider refused the lookup" + (reason.isEmpty() ? "" : ": " + reason));
            }
            String country = json.optString(key, "").trim();
            if (country.isEmpty() && !"country".equals(key)) {
                country = json.optString("country", "").trim();
            }
            if (country.isEmpty()) {
                return GeoAnswer.unavailable(id, Kind.NO_COUNTRY, "no country in response");
            }
            return GeoAnswer.found(id, country);
        } catch (SocketTimeoutException e) {
            return GeoAnswer.unavailable(id, Kind.TIMEOUT, "no answer in "
                    + (CONNECT_TIMEOUT_MS + READ_TIMEOUT_MS) + " ms");
        } catch (InterruptedIOException e) {
            return GeoAnswer.unavailable(id, Kind.TIMEOUT, "read interrupted");
        } catch (IOException e) {
            return aborted
                    ? GeoAnswer.unavailable(id, Kind.CANCELLED, "detection cancelled")
                    : GeoAnswer.unavailable(id, Kind.ERROR, shortReason(e));
        } catch (Exception e) {
            return GeoAnswer.unavailable(id, Kind.ERROR, shortReason(e));
        } finally {
            if (connection != null) {
                OPEN.remove(connection);
                connection.disconnect();
            }
        }
    }

    private static String shortReason(Exception e) {
        String message = e.getMessage();
        return message == null || message.trim().isEmpty()
                ? e.getClass().getSimpleName() : message;
    }

    /**
     * True when the address can never have a public country: RFC1918, loopback, link-local,
     * CGNAT (100.64/10), IPv6 ULA/link-local, multicast, broadcast and the unspecified address.
     */
    static boolean isNonPublic(String ip) {
        try {
            InetAddress address = InetAddress.getByName(ip);
            if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                    || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                    || address.isMulticastAddress()) {
                return true;
            }
            byte[] raw = address.getAddress();
            if (raw.length == 4) {
                int first = raw[0] & 0xFF;
                int second = raw[1] & 0xFF;
                if (first == 100 && second >= 64 && second <= 127) return true;
                if (first == 0 || first >= 224) return true;
            } else if (raw.length == 16) {
                int first = raw[0] & 0xFF;
                if ((first & 0xFE) == 0xFC) return true;
            }
            return false;
        } catch (Exception e) {
            return true;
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
