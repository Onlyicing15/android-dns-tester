package com.onlyicing.dnsconsole.engine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Live OpenRouter model list. Nothing is bundled or guessed: the browser shows only
 * what the provider returned, including its published per-million-token prices.
 * Fetch failures are reported as errors, never replaced with sample data.
 */
public final class ModelCatalog {

    public static final class Model {
        public final String id;
        public final String name;
        public final String provider;
        public final int contextLength;
        public final double promptPerMillion;
        public final double completionPerMillion;
        public final boolean free;

        public Model(String id, String name, String provider, int contextLength,
                     double promptPerMillion, double completionPerMillion) {
            // Malformed provider payloads (explicit JSON null, NaN prices) must not reach the
            // list as null strings or NaN costs: the browser sorts and renders every field.
            this.id = id == null ? "" : id;
            this.name = this.id.isEmpty() && name == null ? "" : (name == null ? this.id : name);
            this.provider = provider == null ? "" : provider;
            this.contextLength = Math.max(0, contextLength);
            double prompt = Double.isFinite(promptPerMillion) && promptPerMillion > 0
                    ? promptPerMillion : 0;
            double completion = Double.isFinite(completionPerMillion) && completionPerMillion > 0
                    ? completionPerMillion : 0;
            this.promptPerMillion = prompt;
            this.completionPerMillion = completion;
            this.free = prompt == 0 && completion == 0;
        }

        public String providerLabel() {
            if (provider.isEmpty()) return "other";
            return Character.toUpperCase(provider.charAt(0)) + provider.substring(1);
        }

        public String contextLabel() {
            if (contextLength <= 0) return "context n/a";
            if (contextLength >= 1000000) {
                return String.format(Locale.US, "%.1fM ctx", contextLength / 1000000.0);
            }
            if (contextLength >= 1000) {
                return String.format(Locale.US, "%.0fk ctx", contextLength / 1000.0);
            }
            return contextLength + " ctx";
        }

        public String priceLabel() {
            if (free) return "free";
            StringBuilder sb = new StringBuilder("$");
            sb.append(money(promptPerMillion)).append(" in / $").append(money(completionPerMillion))
                    .append(" out per 1M");
            return sb.toString();
        }

        private static String money(double value) {
            if (value >= 100) return String.format(Locale.US, "%.0f", value);
            if (value >= 10) return String.format(Locale.US, "%.1f", value);
            if (value >= 1) return String.format(Locale.US, "%.2f", value);
            return String.format(Locale.US, "%.3f", value);
        }
    }

    public interface ModelsCallback {
        void onModels(List<Model> models, String error);
    }

    public interface TestCallback {
        /** success=true only after the provider answered the request itself. */
        void onResult(boolean success, String message);
    }

    private static final String MODELS_ENDPOINT = "https://openrouter.ai/api/v1/models";
    private static final String CHAT_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions";

    private ModelCatalog() {}

    public static void fetch(final String apiKey, final ModelsCallback callback) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection connection = null;
                try {
                    connection = (HttpURLConnection) new URL(MODELS_ENDPOINT).openConnection();
                    connection.setRequestMethod("GET");
                    connection.setConnectTimeout(10000);
                    connection.setReadTimeout(20000);
                    connection.setRequestProperty("Accept", "application/json");
                    connection.setRequestProperty("X-Title", "Pinglens");
                    if (apiKey != null && !apiKey.trim().isEmpty()) {
                        connection.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
                    }
                    int code = connection.getResponseCode();
                    InputStream stream = code >= 200 && code < 300
                            ? connection.getInputStream() : connection.getErrorStream();
                    String raw = readAll(stream);
                    if (code < 200 || code >= 300) {
                        callback.onModels(Collections.<Model>emptyList(),
                                "HTTP " + code + ": " + shorten(raw, 300));
                        return;
                    }
                    List<Model> models = parseModels(raw);
                    if (models.isEmpty()) {
                        callback.onModels(models, "Provider returned an empty model list");
                        return;
                    }
                    callback.onModels(models, null);
                } catch (Exception e) {
                    callback.onModels(Collections.<Model>emptyList(), detail(e));
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
        }, "model-catalog");
        thread.setDaemon(true);
        thread.start();
    }

    public static void testModel(final String apiKey, final String modelId,
                                 final TestCallback callback) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            callback.onResult(false, "No OpenRouter key set — add one in the AI panel");
            return;
        }
        if (modelId == null || modelId.trim().isEmpty()) {
            callback.onResult(false, "Select a model first");
            return;
        }
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection connection = null;
                long started = System.nanoTime();
                try {
                    JSONObject body = new JSONObject();
                    body.put("model", modelId);
                    body.put("max_tokens", 1);
                    JSONArray messages = new JSONArray();
                    messages.put(new JSONObject().put("role", "user").put("content", "ping"));
                    body.put("messages", messages);

                    connection = (HttpURLConnection) new URL(CHAT_ENDPOINT).openConnection();
                    connection.setRequestMethod("POST");
                    connection.setConnectTimeout(10000);
                    connection.setReadTimeout(30000);
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json");
                    connection.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
                    connection.setRequestProperty("X-Title", "Pinglens");
                    try (OutputStream out = connection.getOutputStream()) {
                        out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                    }
                    int code = connection.getResponseCode();
                    long ms = Math.round((System.nanoTime() - started) / 1_000_000.0);
                    String raw = readAll(code >= 200 && code < 300
                            ? connection.getInputStream() : connection.getErrorStream());
                    if (code >= 200 && code < 300) {
                        callback.onResult(true, "HTTP 200 · " + ms + " ms round trip");
                    } else {
                        callback.onResult(false, "HTTP " + code + ": " + shorten(raw, 300));
                    }
                } catch (Exception e) {
                    callback.onResult(false, detail(e));
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
        }, "model-test");
        thread.setDaemon(true);
        thread.start();
    }

    /** Parses the documented {@code /api/v1/models} payload; exposed for tests. */
    public static List<Model> parseModels(String raw) {
        List<Model> models = new ArrayList<>();
        if (raw == null) return models;
        try {
            JSONObject root = raw.trim().startsWith("[")
                    ? new JSONObject().put("data", new JSONArray(raw))
                    : new JSONObject(raw);
            JSONArray data = root.optJSONArray("data");
            if (data == null) return models;
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "").trim();
                if (id.isEmpty()) continue;
                String name = item.optString("name", "").trim();
                // org.json returns the literal "null" for a JSON null; that is not a name.
                if (name.isEmpty() || "null".equalsIgnoreCase(name)) name = id;
                String provider = id.indexOf('/') > 0 ? id.substring(0, id.indexOf('/')) : "";
                int context = item.optInt("context_length", 0);
                JSONObject pricing = item.optJSONObject("pricing");
                double prompt = price(pricing == null ? null : pricing.opt("prompt"));
                double completion = price(pricing == null ? null : pricing.opt("completion"));
                models.add(new Model(id, name, provider, context, prompt, completion));
            }
            Collections.sort(models, new Comparator<Model>() {
                @Override
                public int compare(Model a, Model b) {
                    if (a.free != b.free) return a.free ? -1 : 1;
                    if (a.free) return a.name.compareToIgnoreCase(b.name);
                    int byProvider = a.provider.compareToIgnoreCase(b.provider);
                    if (byProvider != 0) return byProvider;
                    return a.name.compareToIgnoreCase(b.name);
                }
            });
        } catch (Exception ignored) {
            // A malformed payload yields no models; the UI shows the fetch error instead.
        }
        return models;
    }

    private static double price(Object value) {
        if (value == null || value == JSONObject.NULL) return 0;
        try {
            double perToken = Double.parseDouble(String.valueOf(value).trim());
            // "NaN"/"Infinity" parse successfully but would poison the labels and the
            // free/paid split, so they are treated as unknown (free, like a missing price).
            if (!Double.isFinite(perToken) || perToken < 0) return 0;
            return perToken * 1_000_000.0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static String detail(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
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
