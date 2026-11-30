package com.onlyicing.dnsconsole.ui;

import android.content.Context;
import android.content.SharedPreferences;

import com.onlyicing.dnsconsole.engine.EdgeResult;
import com.onlyicing.dnsconsole.engine.ResultRow;
import com.onlyicing.dnsconsole.engine.RunSummary;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Keeps the last runs (numbers only) so a resolver can be compared over time. */
public final class HistoryStore {

    private static final String PREFS = "dns_console_history";
    private static final int MAX_RUNS = 30;

    public static final class Row {
        public final String name;
        public final String address;
        public final double median;
        public final double jitter;
        public final double failPct;
        public final int rank;

        Row(String name, String address, double median, double jitter, double failPct, int rank) {
            this.name = name;
            this.address = address;
            this.median = median;
            this.jitter = jitter;
            this.failPct = failPct;
            this.rank = rank;
        }
    }

    public static final class Entry {
        public final long startedAt;
        public final long durationMs;
        public final boolean cancelled;
        public final String transport;
        public final int samples;
        public final String targetName;
        public final String targetKey;
        public final double edgeMedian;
        public final List<Row> rows;

        Entry(long startedAt, long durationMs, boolean cancelled, String transport, int samples,
              String targetName, String targetKey, double edgeMedian, List<Row> rows) {
            this.startedAt = startedAt;
            this.durationMs = durationMs;
            this.cancelled = cancelled;
            this.transport = transport;
            this.samples = samples;
            this.targetName = targetName;
            this.targetKey = targetKey;
            this.edgeMedian = edgeMedian;
            this.rows = rows;
        }

        public String when() {
            return new SimpleDateFormat("dd MMM HH:mm", Locale.US).format(new Date(startedAt));
        }

        public Row best() {
            for (Row row : rows) {
                if (row.rank == 1) return row;
            }
            return null;
        }
    }

    private final SharedPreferences prefs;

    public HistoryStore(Context context) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public List<Entry> all() {
        List<Entry> out = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs.getString("runs", "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                List<Row> rows = new ArrayList<>();
                JSONArray rowArray = object.optJSONArray("rows");
                if (rowArray != null) {
                    for (int r = 0; r < rowArray.length(); r++) {
                        JSONObject row = rowArray.optJSONObject(r);
                        if (row == null) continue;
                        rows.add(new Row(row.optString("name"), row.optString("address"),
                                row.optDouble("median", 0), row.optDouble("jitter", 0),
                                row.optDouble("fail", 0), row.optInt("rank", 0)));
                    }
                }
                out.add(new Entry(object.optLong("at"), object.optLong("duration"),
                        object.optBoolean("cancelled"), object.optString("transport", "UDP"),
                        object.optInt("samples"), object.optString("targetName"),
                        object.optString("targetKey"), object.optDouble("edge", 0), rows));
            }
        } catch (Exception ignored) {
            // A corrupt history reads as empty rather than crashing the panel.
        }
        return out;
    }

    /** Records the rows of one target; a run with several targets keeps the active one. */
    public void add(RunSummary summary, String activeTargetKey) {
        if (summary == null || summary.isEmpty()) return;
        String targetKey = activeTargetKey;
        if (targetKey == null || summary.target(targetKey) == null) {
            targetKey = summary.targets.isEmpty() ? null : summary.targets.get(0).key;
        }
        if (targetKey == null) return;
        List<ResultRow> rows = summary.rowsFor(targetKey);
        if (rows.isEmpty()) return;

        JSONObject entry = new JSONObject();
        try {
            entry.put("at", summary.startedAt);
            entry.put("duration", summary.durationMs);
            entry.put("cancelled", summary.cancelled);
            entry.put("transport", summary.config.tcp ? "TCP" : "UDP");
            entry.put("samples", summary.config.samples);
            entry.put("targetName", summary.target(targetKey) == null ? targetKey
                    : summary.target(targetKey).name);
            entry.put("targetKey", targetKey);
            EdgeResult edge = summary.edgeFor(targetKey);
            entry.put("edge", edge != null && edge.hasMeasurement() ? edge.median : 0);
            JSONArray rowArray = new JSONArray();
            for (ResultRow row : rows) {
                JSONObject encoded = new JSONObject();
                encoded.put("name", row.resolver.name);
                encoded.put("address", row.resolver.address);
                encoded.put("median", round(row.median));
                encoded.put("jitter", round(row.jitter));
                encoded.put("fail", round(100.0 - row.successRate * 100.0));
                encoded.put("rank", row.rank);
                rowArray.put(encoded);
            }
            entry.put("rows", rowArray);

            List<Entry> existing = all();
            JSONArray array = new JSONArray();
            array.put(entry);
            for (int i = 0; i < existing.size() && array.length() < MAX_RUNS; i++) {
                array.put(encode(existing.get(i)));
            }
            prefs.edit().putString("runs", array.toString()).apply();
        } catch (Exception ignored) {
            // An unencodable run is simply not stored.
        }
    }

    public void clear() {
        prefs.edit().remove("runs").apply();
    }

    public static String csv(List<Entry> entries) {
        StringBuilder sb = new StringBuilder();
        sb.append("run_started,transport,samples,target,resolver,address,median_ms,jitter_ms,fail_pct,rank\n");
        for (Entry entry : entries) {
            for (Row row : entry.rows) {
                sb.append(new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
                                .format(new Date(entry.startedAt))).append(',')
                        .append(entry.transport).append(',')
                        .append(entry.samples).append(',')
                        .append(csvField(entry.targetName)).append(',')
                        .append(csvField(row.name)).append(',')
                        .append(csvField(row.address)).append(',')
                        .append(fmt(row.median)).append(',')
                        .append(fmt(row.jitter)).append(',')
                        .append(fmt(row.failPct)).append(',')
                        .append(row.rank).append('\n');
            }
        }
        return sb.toString();
    }

    public static String resultsCsv(RunSummary summary) {
        StringBuilder sb = new StringBuilder();
        sb.append("target,resolver,address,median_ms,jitter_ms,p95_ms,min_ms,max_ms,fail_pct,attempts,rank,eligible,edge_connect_ms\n");
        if (summary == null) return sb.toString();
        for (com.onlyicing.dnsconsole.engine.TargetService target : summary.targets) {
            for (ResultRow row : summary.rowsFor(target.key)) {
                EdgeResult edge = summary.edgeFor(target.key);
                sb.append(csvField(target.name)).append(',')
                        .append(csvField(row.resolver.name)).append(',')
                        .append(csvField(row.resolver.address)).append(',')
                        .append(fmt(row.median)).append(',')
                        .append(fmt(row.jitter)).append(',')
                        .append(fmt(row.p95)).append(',')
                        .append(fmt(row.min)).append(',')
                        .append(fmt(row.max)).append(',')
                        .append(fmt(100.0 - row.successRate * 100.0)).append(',')
                        .append(row.attempts()).append(',')
                        .append(row.rank).append(',')
                        .append(row.eligible ? "yes" : "no").append(',')
                        .append(edge != null && edge.hasMeasurement() ? fmt(edge.median) : "")
                        .append('\n');
            }
        }
        return sb.toString();
    }

    private static JSONObject encode(Entry entry) throws Exception {
        JSONObject object = new JSONObject();
        object.put("at", entry.startedAt);
        object.put("duration", entry.durationMs);
        object.put("cancelled", entry.cancelled);
        object.put("transport", entry.transport);
        object.put("samples", entry.samples);
        object.put("targetName", entry.targetName);
        object.put("targetKey", entry.targetKey);
        object.put("edge", entry.edgeMedian);
        JSONArray rows = new JSONArray();
        for (Row row : entry.rows) {
            JSONObject encoded = new JSONObject();
            encoded.put("name", row.name);
            encoded.put("address", row.address);
            encoded.put("median", row.median);
            encoded.put("jitter", row.jitter);
            encoded.put("fail", row.failPct);
            encoded.put("rank", row.rank);
            rows.put(encoded);
        }
        object.put("rows", rows);
        return object;
    }

    private static double round(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static String fmt(double value) {
        return String.format(Locale.US, "%.1f", value);
    }

    private static String csvField(String value) {
        String clean = value == null ? "" : value;
        if (clean.indexOf(',') >= 0 || clean.indexOf('"') >= 0) {
            return '"' + clean.replace("\"", "\"\"") + '"';
        }
        return clean;
    }
}
