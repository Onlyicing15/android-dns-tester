package com.onlyicing.dnsconsole.ui;

import android.content.Context;
import android.content.SharedPreferences;

import com.onlyicing.dnsconsole.engine.BufferbloatAnalyzer;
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

    /** One loaded-latency (bufferbloat) run: medians per phase plus the verdict inputs. */
    public static final class BloatEntry {
        public final long at;
        public final String path;
        public final double idle;
        public final double download;
        public final double upload;
        public final double combined;
        public final int downGrade;
        public final int upGrade;
        public final long downBytes;
        public final long upBytes;
        public final long durationMs;
        public final boolean cancelled;

        BloatEntry(long at, String path, double idle, double download, double upload,
                   double combined, int downGrade, int upGrade, long downBytes, long upBytes,
                   long durationMs, boolean cancelled) {
            this.at = at;
            this.path = path;
            this.idle = idle;
            this.download = download;
            this.upload = upload;
            this.combined = combined;
            this.downGrade = downGrade;
            this.upGrade = upGrade;
            this.downBytes = downBytes;
            this.upBytes = upBytes;
            this.durationMs = durationMs;
            this.cancelled = cancelled;
        }

        public String when() {
            return new SimpleDateFormat("dd MMM HH:mm", Locale.US).format(new Date(at));
        }

        public double increase(double phase) {
            return idle > 0 && phase > 0 ? phase - idle : -1;
        }
    }

    /** Keeps the last 20 loaded-latency runs so both paths can be compared over time. */
    public void addBufferbloat(BufferbloatAnalyzer.Result result) {
        if (result == null || result.idle == null || !result.idle.measured()) return;
        try {
            JSONArray array = new JSONArray(prefs.getString("bufferbloat", "[]"));
            JSONObject entry = new JSONObject();
            entry.put("at", result.startedAt);
            entry.put("path", result.pathLabel);
            entry.put("idle", round(result.idle.median));
            entry.put("down", result.download == null ? 0 : round(result.download.median));
            entry.put("up", result.upload == null ? 0 : round(result.upload.median));
            entry.put("both", result.combined == null ? 0 : round(result.combined.median));
            entry.put("downGrade", gradeInt(result.grade(result.download)));
            entry.put("upGrade", gradeInt(result.grade(result.upload)));
            entry.put("downBytes", result.downloadBytes);
            entry.put("upBytes", result.uploadBytes);
            entry.put("duration", result.durationMs);
            entry.put("cancelled", result.cancelled);
            JSONArray next = new JSONArray();
            next.put(entry);
            for (int i = 0; i < array.length() && next.length() < 20; i++) {
                JSONObject existing = array.optJSONObject(i);
                if (existing != null) next.put(existing);
            }
            prefs.edit().putString("bufferbloat", next.toString()).apply();
        } catch (Exception ignored) {
            // An unencodable result is simply not stored.
        }
    }

    public List<BloatEntry> bufferbloat() {
        List<BloatEntry> out = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs.getString("bufferbloat", "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                out.add(new BloatEntry(object.optLong("at"), object.optString("path", ""),
                        object.optDouble("idle", 0), object.optDouble("down", 0),
                        object.optDouble("up", 0), object.optDouble("both", 0),
                        object.optInt("downGrade", 0), object.optInt("upGrade", 0),
                        object.optLong("downBytes"), object.optLong("upBytes"),
                        object.optLong("duration"), object.optBoolean("cancelled")));
            }
        } catch (Exception ignored) {
            // Corrupt history reads as empty.
        }
        return out;
    }

    public static String bufferbloatCsv(List<BloatEntry> entries) {
        StringBuilder sb = new StringBuilder();
        sb.append("run_started,path,idle_ms,download_ms,upload_ms,combined_ms,"
                + "download_added_ms,upload_added_ms,down_grade,up_grade,down_bytes,up_bytes,"
                + "duration_ms,cancelled\n");
        for (BloatEntry entry : entries) {
            sb.append(new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
                            .format(new Date(entry.at))).append(',')
                    .append(csvField(entry.path)).append(',')
                    .append(fmt(entry.idle)).append(',')
                    .append(fmt(entry.download)).append(',')
                    .append(fmt(entry.upload)).append(',')
                    .append(fmt(entry.combined)).append(',')
                    .append(fmt(entry.increase(entry.download))).append(',')
                    .append(fmt(entry.increase(entry.upload))).append(',')
                    .append(gradeLetter(entry.downGrade)).append(',')
                    .append(gradeLetter(entry.upGrade)).append(',')
                    .append(entry.downBytes).append(',')
                    .append(entry.upBytes).append(',')
                    .append(entry.durationMs).append(',')
                    .append(entry.cancelled).append('\n');
        }
        return sb.toString();
    }

    private static int gradeInt(String grade) {
        if (grade == null || grade.isEmpty()) return 0;
        switch (grade.charAt(0)) {
            case 'A': return 5;
            case 'B': return 4;
            case 'C': return 3;
            case 'D': return 2;
            case 'F': return 1;
            default: return 0;
        }
    }

    private static String gradeLetter(int value) {
        switch (value) {
            case 5: return "A";
            case 4: return "B";
            case 3: return "C";
            case 2: return "D";
            case 1: return "F";
            default: return "?";
        }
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

    /**
     * Compares two recorded runs by resolver address: median and jitter deltas, plus what
     * appeared or disappeared. Only stored measurements are compared.
     */
    public static String compare(Entry current, Entry previous) {
        if (current == null || previous == null) return "two runs are required";
        StringBuilder sb = new StringBuilder();
        sb.append("Run comparison\n");
        sb.append("previous: ").append(previous.when()).append(" · ").append(previous.transport)
                .append(" · ").append(previous.samples).append(" samples · ")
                .append(previous.targetName).append('\n');
        sb.append("current:  ").append(current.when()).append(" · ").append(current.transport)
                .append(" · ").append(current.samples).append(" samples · ")
                .append(current.targetName).append('\n');
        if (!previous.targetKey.equals(current.targetKey)) {
            sb.append("warning: different targets were measured\n");
        }
        if (!previous.transport.equals(current.transport)) {
            sb.append("warning: different transports (different test conditions)\n");
        }
        java.util.Map<String, Row> before = new java.util.LinkedHashMap<>();
        for (Row row : previous.rows) before.put(row.address.toLowerCase(Locale.ROOT), row);
        java.util.Set<String> seen = new java.util.HashSet<>();
        sb.append("\nresolver,address,previous_ms,current_ms,delta_ms,previous_jitter,current_jitter\n");
        for (Row row : current.rows) {
            String key = row.address.toLowerCase(Locale.ROOT);
            seen.add(key);
            Row old = before.get(key);
            if (old == null) {
                sb.append(csvField(row.name)).append(',').append(csvField(row.address))
                        .append(",new,").append(fmt(row.median)).append(",,")
                        .append(fmt(old == null ? 0 : old.jitter)).append(',')
                        .append(fmt(row.jitter)).append('\n');
                continue;
            }
            double delta = row.median - old.median;
            sb.append(csvField(row.name)).append(',').append(csvField(row.address)).append(',')
                    .append(fmt(old.median)).append(',').append(fmt(row.median)).append(',')
                    .append(String.format(Locale.US, "%+.1f", delta)).append(',')
                    .append(fmt(old.jitter)).append(',').append(fmt(row.jitter)).append('\n');
        }
        for (Row row : previous.rows) {
            if (!seen.contains(row.address.toLowerCase(Locale.ROOT))) {
                sb.append(csvField(row.name)).append(',').append(csvField(row.address))
                        .append(',').append(fmt(row.median)).append(",removed,,")
                        .append(fmt(row.jitter)).append(",\n");
            }
        }
        return sb.toString();
    }

    /** CSV for a partial unit set (a run still in progress, or a discovery scan). */
    public static String partialCsv(List<com.onlyicing.dnsconsole.engine.UnitResult> units,
                                     String targetKey) {
        if (units == null || targetKey == null) return "target,resolver,address,median_ms\n";
        List<ResultRow> rows = com.onlyicing.dnsconsole.engine.RunSummary.rowsFor(units, targetKey);
        StringBuilder sb = new StringBuilder();
        sb.append("target,resolver,address,country,median_ms,jitter_ms,p95_ms,samples,fail_pct,rank,eligible\n");
        for (ResultRow row : rows) {
            sb.append(csvField(row.target.name)).append(',')
                    .append(csvField(row.resolver.name)).append(',')
                    .append(csvField(row.resolver.address)).append(',')
                    .append(csvField(row.resolver.hasCountry() ? row.resolver.countryCode : ""))
                    .append(',').append(fmt(row.median)).append(',')
                    .append(fmt(row.jitter)).append(',').append(fmt(row.p95)).append(',')
                    .append(row.samples.size()).append(',')
                    .append(fmt(100.0 - row.successRate * 100.0)).append(',')
                    .append(row.rank).append(',').append(row.eligible ? "yes" : "no").append('\n');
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
