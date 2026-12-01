package com.onlyicing.dnsconsole.engine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Optional AI analysis. The prompt contains only numbers the benchmark actually
 * measured; the model is told not to invent anything. The key is supplied by the
 * user and stored on the device only.
 */
public final class AiClient {

    public static final String DEFAULT_MODEL = "openai/gpt-4o-mini";
    private static final String ENDPOINT = "https://openrouter.ai/api/v1/chat/completions";

    public interface Callback {
        void onResult(String text, String error);
    }

    private AiClient() {}

    public static void analyze(final String apiKey, final String model, final String prompt,
                               final Callback callback) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection connection = null;
                try {
                    JSONObject body = new JSONObject();
                    body.put("model", model);
                    body.put("temperature", 0.2);
                    JSONArray messages = new JSONArray();
                    messages.put(new JSONObject()
                            .put("role", "system")
                            .put("content", "You are a network measurement analyst. Use only the "
                                    + "measurements supplied. Never invent a number, a resolver, or a "
                                    + "country. Distinguish DNS resolution time from TCP connect time. "
                                    + "Be concise."));
                    messages.put(new JSONObject().put("role", "user").put("content", prompt));
                    body.put("messages", messages);

                    byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                    connection = (HttpURLConnection) new URL(ENDPOINT).openConnection();
                    connection.setRequestMethod("POST");
                    connection.setConnectTimeout(10000);
                    connection.setReadTimeout(60000);
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json");
                    connection.setRequestProperty("Authorization", "Bearer " + apiKey);
                    connection.setRequestProperty("HTTP-Referer", "https://github.com/Onlyicing1/Dns");
                    connection.setRequestProperty("X-Title", "Pinglens");
                    try (OutputStream out = connection.getOutputStream()) {
                        out.write(payload);
                    }

                    int code = connection.getResponseCode();
                    InputStream stream = code >= 200 && code < 300
                            ? connection.getInputStream() : connection.getErrorStream();
                    String raw = readAll(stream);
                    if (code < 200 || code >= 300) {
                        callback.onResult(null, "HTTP " + code + ": " + shorten(raw, 400));
                        return;
                    }
                    JSONObject json = new JSONObject(raw);
                    JSONArray choices = json.optJSONArray("choices");
                    if (choices == null || choices.length() == 0) {
                        callback.onResult(null, "provider returned no choices");
                        return;
                    }
                    JSONObject message = choices.getJSONObject(0).optJSONObject("message");
                    String content = message == null ? "" : message.optString("content", "");
                    if (content.trim().isEmpty()) {
                        callback.onResult(null, "provider returned an empty answer");
                    } else {
                        callback.onResult(content.trim(), null);
                    }
                } catch (Exception e) {
                    String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    callback.onResult(null, detail);
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
        }, "dns-ai");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Builds a factual prompt from a row set that may be partial (a run still in progress)
     * or a selected subset. Large tables are summarised: the model sees a bounded top slice
     * plus counts, country statistics and anomalies, never thousands of raw rows.
     */
    public static String buildPrompt(List<ResultRow> rows, String conditions, String scope,
                                     int totalRows, String pathLabel) {
        StringBuilder sb = new StringBuilder();
        sb.append("Measured DNS data from an Android phone.\n\n");
        sb.append("Scope: ").append(scope).append(" · rows in this view: ").append(rows.size());
        if (totalRows > rows.size()) sb.append(" of ").append(totalRows);
        sb.append('\n');
        if (conditions != null && !conditions.isEmpty()) {
            sb.append("Conditions: ").append(conditions).append('\n');
        }
        if (pathLabel != null && !pathLabel.isEmpty()) {
            sb.append("Network path: ").append(pathLabel).append('\n');
        }
        sb.append("Method: every timed DNS query used a random leading label so it could not be ")
                .append("served from cache; the clock covers only the DNS exchange. ")
                .append("TCP means a separate handshake to the resolver on port 53.\n\n");

        int eligible = 0;
        int unverified = 0;
        int lossy = 0;
        int spiky = 0;
        int withTcp = 0;
        java.util.Map<String, Integer> countries = new java.util.LinkedHashMap<>();
        for (ResultRow row : rows) {
            if (row.eligible) eligible++;
            if (row.verifiedHosts < row.hostCount) unverified++;
            if (row.successRate < 0.999) lossy++;
            if (row.median > 0 && row.jitter > row.median * 2) spiky++;
            if (row.tcpMs > 0) withTcp++;
            String country = row.resolver.hasCountry() ? row.resolver.countryCode : "unknown";
            Integer count = countries.get(country);
            countries.put(country, count == null ? 1 : count + 1);
        }
        sb.append("Summary: ").append(eligible).append(" eligible, ").append(rows.size() - eligible)
                .append(" not eligible, ").append(unverified).append(" with an unverified host, ")
                .append(lossy).append(" with missed replies, ").append(spiky)
                .append(" with jitter above twice their median, ").append(withTcp)
                .append(" with a TCP handshake measurement.\n");
        if (!countries.isEmpty()) {
            sb.append("Countries in this view: ");
            boolean first = true;
            for (java.util.Map.Entry<String, Integer> entry : countries.entrySet()) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(entry.getKey()).append('=').append(entry.getValue());
            }
            sb.append('\n');
        }

        int limit = rows.size() > 60 ? 12 : rows.size();
        sb.append("\nresolver | address | country | median_ms | jitter_ms | p95_ms | samples | ")
                .append("failures_pct | tcp_ms | confidence_pct | eligible | rank\n");
        for (int i = 0; i < limit; i++) {
            ResultRow row = rows.get(i);
            sb.append(row.resolver.name).append(" (").append(row.resolver.address).append(") | ")
                    .append(row.resolver.hasCountry() ? row.resolver.countryCode : "unknown").append(" | ")
                    .append(fmt(row.median)).append(" | ")
                    .append(fmt(row.jitter)).append(" | ")
                    .append(fmt(row.p95)).append(" | ")
                    .append(row.samples.size()).append(" | ")
                    .append(String.format(Locale.US, "%.1f", 100.0 - row.successRate * 100.0))
                    .append(" | ")
                    .append(row.tcpMs > 0 ? fmt(row.tcpMs) : "not measured").append(" | ")
                    .append(Ranking.confidencePercent(row)).append(" | ")
                    .append(row.eligible ? "yes" : "no").append(" | ")
                    .append(row.rank == 0 ? "-" : String.valueOf(row.rank)).append('\n');
        }
        if (limit < rows.size()) {
            sb.append("… and ").append(rows.size() - limit)
                    .append(" more rows, omitted to keep the summary bounded.\n");
        }
        sb.append("\nGive: (1) the best resolver and one backup, (2) the numbers that justify ")
                .append("each, (3) any caveats visible in the data — especially rows that were ")
                .append("not eligible or whose country is unknown. Do not invent measurements.");
        return sb.toString();
    }

    /** Builds a compact, factual prompt from a finished run. */
    public static String buildPrompt(RunSummary summary, String activeTargetKey) {
        StringBuilder sb = new StringBuilder();
        sb.append("Measured DNS benchmark data from an Android phone.\n\n");
        sb.append("Method: every timed DNS query used a random leading label so it could not be ")
                .append("served from cache; the clock covers only the DNS exchange. Endpoint columns ")
                .append("are TCP connects to the service's real host, timed after the system resolver ")
                .append("returned an address (no DNS time included).\n\n");
        sb.append("Transport: ").append(summary.config.transportLabel())
                .append(", samples per resolver/host: ").append(summary.config.samples)
                .append(", timeout: ").append(summary.config.timeoutMs).append(" ms\n");
        sb.append("Duration: ").append(String.format(Locale.US, "%.1f", summary.durationMs / 1000.0))
                .append(" s\n");

        for (TargetService target : summary.targets) {
            List<ResultRow> rows = summary.rowsFor(target.key);
            if (rows.isEmpty()) continue;
            sb.append("\nTarget ").append(target.name).append(" (hosts: ")
                    .append(target.hostsLabel()).append(")\n");
            sb.append("resolver | median_ms | jitter_ms | p95_ms | loss_pct | spikes | eligible | rank\n");
            for (ResultRow row : rows) {
                int loss = (int) Math.round(100.0 - row.successRate * 100.0);
                sb.append(row.resolver.name).append(" (").append(row.resolver.address).append(") | ")
                        .append(fmt(row.median)).append(" | ")
                        .append(fmt(row.jitter)).append(" | ")
                        .append(fmt(row.p95)).append(" | ")
                        .append(loss).append(" | ")
                        .append(row.spikes).append(" | ")
                        .append(row.eligible ? "yes" : "no (" + ineligibility(row) + ")").append(" | ")
                        .append(row.rank == 0 ? "-" : String.valueOf(row.rank)).append("\n");
            }
            EdgeResult edge = summary.edgeFor(target.key);
            if (edge != null) {
                sb.append("endpoint connect (TCP ").append(target.port).append("): ");
                if (edge.hasMeasurement()) {
                    sb.append(edge.address).append(" median ").append(fmt(edge.median))
                            .append(" ms, jitter ").append(fmt(edge.jitter))
                            .append(" ms, loss ")
                            .append((int) Math.round(100.0 - edge.successRate * 100.0)).append("%\n");
                } else {
                    sb.append("unreachable (").append(edge.error).append(")\n");
                }
            }
        }

        if (activeTargetKey != null) {
            TargetService active = summary.target(activeTargetKey);
            if (active != null) {
                sb.append("\nThe user is currently looking at target: ").append(active.name).append("\n");
            }
        }
        sb.append("\nGive: (1) the best resolver and one backup, (2) the numbers that justify each, ")
                .append("(3) any caveats visible in the data. Do not invent measurements.");
        return sb.toString();
    }

    private static String ineligibility(ResultRow row) {
        if (row.hostCount > 0 && row.verifiedHosts < row.hostCount) return "did not resolve a target host";
        if (row.samples.size() < Ranking.MIN_SAMPLES) return "too few samples";
        return "loss above 10%";
    }

    private static String fmt(double value) {
        return String.format(Locale.US, "%.1f", value);
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = in.read(chunk)) != -1) buffer.write(chunk, 0, read);
        in.close();
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        String clean = s.replace('\n', ' ').trim();
        return clean.length() <= max ? clean : clean.substring(0, max) + "…";
    }
}
