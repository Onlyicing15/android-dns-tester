package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Turns the four latency phases into a verdict. Pure arithmetic on measured samples: no
 * sample means no number, and an unavailable phase is labelled instead of being replaced
 * with a plausible-looking constant.
 */
public final class BufferbloatAnalyzer {

    /** Statistics for one phase of the test. */
    public static final class Phase {
        public final String name;
        public final double[] rtts;
        public final int failures;
        public final double median;
        public final double p95;
        public final double jitter;
        public final double lossPct;
        public final double min;
        public final double max;
        public final long bytes;

        Phase(String name, double[] rtts, int failures, long bytes) {
            this.name = name;
            this.rtts = rtts == null ? new double[0] : rtts;
            this.failures = Math.max(0, failures);
            this.bytes = bytes;
            double[] sorted = this.rtts.clone();
            Arrays.sort(sorted);
            this.median = percentile(sorted, 50);
            this.p95 = percentile(sorted, 95);
            this.min = sorted.length == 0 ? 0 : sorted[0];
            this.max = sorted.length == 0 ? 0 : sorted[sorted.length - 1];
            this.jitter = jitter(this.rtts);
            int total = this.rtts.length + this.failures;
            this.lossPct = total == 0 ? 0 : 100.0 * this.failures / total;
        }

        public boolean measured() {
            return rtts.length > 0;
        }

        public String medianText() {
            return measured() ? fmt(median) + " ms" : "unknown";
        }
    }

    public enum Primary { NONE, DOWNLOAD, UPLOAD, BOTH, UNKNOWN }

    public static final class Result {
        public final Phase idle;
        public final Phase download;
        public final Phase upload;
        public final Phase combined;
        public final long durationMs;
        public final long downloadBytes;
        public final long uploadBytes;
        public final boolean cancelled;
        public final String pathLabel;
        public final String error;
        public final long startedAt;

        Result(Phase idle, Phase download, Phase upload, Phase combined, long durationMs,
               long downloadBytes, long uploadBytes, boolean cancelled, String pathLabel,
               String error, long startedAt) {
            this.idle = idle;
            this.download = download;
            this.upload = upload;
            this.combined = combined;
            this.durationMs = durationMs;
            this.downloadBytes = downloadBytes;
            this.uploadBytes = uploadBytes;
            this.cancelled = cancelled;
            this.pathLabel = pathLabel == null ? "" : pathLabel;
            this.error = error == null ? "" : error;
            this.startedAt = startedAt;
        }

        public boolean hasMeasurement() {
            if (idle == null || !idle.measured()) return false;
            return (download != null && download.measured())
                    || (upload != null && upload.measured())
                    || (combined != null && combined.measured());
        }

        /**
         * Added median latency of a phase over idle. Clamped at zero: a loaded phase that
         * measured *faster* than idle is noise, not a negative increase. -1 means the phase
         * or the idle baseline could not be measured.
         */
        public double increase(Phase phase) {
            if (phase == null || !phase.measured() || idle == null || !idle.measured()) return -1;
            return Math.max(0, phase.median - idle.median);
        }

        public boolean measured(Phase phase) {
            return phase != null && phase.measured();
        }

        public Primary primary() {
            boolean hasDown = measured(download);
            boolean hasUp = measured(upload);
            if (!hasDown && !hasUp) return Primary.UNKNOWN;
            double down = hasDown ? increase(download) : -1;
            double up = hasUp ? increase(upload) : -1;
            if (!hasDown) return up >= 15 ? Primary.UPLOAD : Primary.NONE;
            if (!hasUp) return down >= 15 ? Primary.DOWNLOAD : Primary.NONE;
            if (down < 15 && up < 15) return Primary.NONE;
            if (Math.abs(down - up) < 10) return Primary.BOTH;
            return down > up ? Primary.DOWNLOAD : Primary.UPLOAD;
        }

        public String grade(Phase phase) {
            double added = increase(phase);
            if (added < 0 || !measured(phase)) return "?";
            if (added < 30) return "A";
            if (added < 60) return "B";
            if (added < 100) return "C";
            if (added < 200) return "D";
            return "F";
        }

        public String grade() {
            String d = grade(download);
            String u = grade(upload);
            String c = combined == null ? "" : grade(combined);
            return "down " + d + " · up " + u + (c.isEmpty() ? "" : " · both " + c);
        }

        public String primaryText() {
            switch (primary()) {
                case DOWNLOAD:
                    return "download-side congestion";
                case UPLOAD:
                    return "upload-side congestion";
                case BOTH:
                    return "both directions congested";
                case NONE:
                    return "no significant loaded-latency increase";
                default:
                    return "not enough measurements";
            }
        }

        /** Confidence from the number of successful probes per phase and the coverage. */
        public String confidenceText() {
            int minSamples = Integer.MAX_VALUE;
            for (Phase phase : phases()) {
                if (phase == null) continue;
                minSamples = Math.min(minSamples, phase.rtts.length);
            }
            if (minSamples == Integer.MAX_VALUE || minSamples == 0) return "low — no samples";
            if (minSamples >= 20) return "high — " + minSamples + "+ probes per phase";
            if (minSamples >= 8) return "medium — " + minSamples + " probes per phase";
            return "low — only " + minSamples + " probes per phase";
        }

        public List<Phase> phases() {
            List<Phase> list = new ArrayList<>();
            list.add(idle);
            list.add(download);
            list.add(upload);
            if (combined != null) list.add(combined);
            return list;
        }

        public String summaryLine() {
            if (!hasMeasurement()) {
                return error.isEmpty() ? "No measurement" : "No measurement — " + error;
            }
            return "+" + fmt(increase(download)) + " ms down · +" + fmt(increase(upload))
                    + " ms up" + (combined == null ? "" : " · +" + fmt(increase(combined))
                    + " ms both") + " vs idle " + fmt(idle.median) + " ms";
        }
    }

    private BufferbloatAnalyzer() {}

    public static Phase phase(String name, double[] rtts, int failures, long bytes) {
        return new Phase(name, rtts, failures, bytes);
    }

    /** Result assembled from already-measured phases (used by tests and by resume). */
    public static Result of(Phase idle, Phase download, Phase upload, Phase combined,
                            long durationMs, long downloadBytes, long uploadBytes,
                            boolean cancelled, String pathLabel) {
        return new Result(idle, download, upload, combined, durationMs, downloadBytes,
                uploadBytes, cancelled, pathLabel, "", System.currentTimeMillis());
    }

    public static Result unknown(String pathLabel, String reason) {
        return new Result(null, null, null, null, 0, 0, 0, false, pathLabel, reason,
                System.currentTimeMillis());
    }

    /**
     * What the numbers say the user should do. Every line is derived from a measurement;
     * none of them claims the app can change router settings, because it cannot.
     */
    public static List<String> recommendations(Result result) {
        List<String> out = new ArrayList<>();
        if (result == null || !result.hasMeasurement()) return out;
        Primary primary = result.primary();
        boolean downBad = result.grade(result.download).compareTo("B") > 0;
        boolean upBad = result.grade(result.upload).compareTo("B") > 0;
        double worst = Math.max(0, Math.max(result.increase(result.download),
                result.increase(result.upload)));

        if (primary == Primary.NONE) {
            out.add("Loaded latency stayed within " + (int) Math.max(0, worst)
                    + " ms of idle: this connection already queues well under load.");
        } else {
            out.add("Loaded latency rose by " + fmt(worst) + " ms ("
                    + result.primaryText() + "). That queueing is what makes games stutter"
                    + " while something is downloading.");
        }
        if (downBad) {
            out.add("Download-side: ask for ingress shaping — on OpenWrt, SQM with cake and"
                    + " a downstream limit around 85–95% of your measured speed; on other"
                    + " routers, enable their bandwidth limiter / QoS for download.");
        }
        if (upBad) {
            out.add("Upload-side: shape egress to ~90% of your upload speed (SQM cake or the"
                    + " router's upload QoS). Upload congestion is the usual cause of"
                    + " high ping while streaming or in cloud backups.");
        }
        if (result.combined != null && result.combined.measured()
                && result.increase(result.combined) > worst + 10) {
            out.add("Both directions together are worse than either alone, which points at a"
                    + " shared queue (router CPU or buffer) rather than one saturated link.");
        }
        if (result.idle != null && result.idle.jitter > 8) {
            out.add("Idle jitter is " + fmt(result.idle.jitter) + " ms before any load: check"
                    + " Wi-Fi interference or a congested channel; a wired test isolates it.");
        }
        if (result.download != null && result.download.lossPct > 1) {
            out.add("Packet loss of " + fmt(result.download.lossPct) + "% under download load:"
                    + " the link or the Wi-Fi hop is dropping traffic, not just queueing.");
        }
        out.add("These are recommendations only — the app has no authorised access to your"
                + " router and cannot change any setting for you.");
        return out;
    }

    /** Plain-text report with method, budgets and limits, for copy/export. */
    public static String report(Result result, BufferbloatConfig config) {
        if (result == null) return "No loaded-latency measurement yet.\n";
        StringBuilder sb = new StringBuilder();
        sb.append("Pinglens loaded-latency (bufferbloat) report\n");
        sb.append("Path: ").append(result.pathLabel.isEmpty() ? "default network"
                : result.pathLabel).append('\n');
        sb.append("Started: ").append(result.startedAt).append(" · duration ")
                .append(result.durationMs / 1000.0).append("s")
                .append(result.cancelled ? " (cancelled)" : "").append('\n');
        if (!result.error.isEmpty()) sb.append("Error: ").append(result.error).append('\n');
        for (Phase phase : result.phases()) {
            if (phase == null) continue;
            sb.append(phase.name).append(": median ").append(phase.medianText())
                    .append(" · p95 ").append(phase.measured() ? fmt(phase.p95) + " ms" : "unknown")
                    .append(" · jitter ").append(phase.measured() ? fmt(phase.jitter) + " ms" : "unknown")
                    .append(" · loss ").append(fmt(phase.lossPct)).append("%")
                    .append(" · ").append(phase.rtts.length).append(" samples")
                    .append(phase.bytes > 0 ? " · " + (phase.bytes / 1024 / 1024) + " MB" : "")
                    .append('\n');
        }
        sb.append("Added latency: down ").append(fmt(result.increase(result.download)))
                .append(" ms · up ").append(fmt(result.increase(result.upload)));
        if (result.combined != null) {
            sb.append(" · both ").append(fmt(result.increase(result.combined)));
        }
        sb.append(" ms\nGrades: ").append(result.grade()).append('\n');
        sb.append("Primary finding: ").append(result.primaryText()).append('\n');
        sb.append("Confidence: ").append(result.confidenceText()).append('\n');
        for (String line : recommendations(result)) sb.append("- ").append(line).append('\n');
        sb.append("Method: a TCP handshake to the probe endpoint is sampled every ")
                .append(config == null ? 250 : config.probeIntervalMs)
                .append(" ms while real HTTP traffic is generated by the app over the same")
                .append(" path. Budgets: ")
                .append(config == null ? "default" : config.trafficEstimate()).append(".\n");
        sb.append("Limits: handshake RTT includes the TCP stack, not only the radio; a single")
                .append(" probe host measures the path to that host, not the whole internet;")
                .append(" Wi-Fi and mobile links vary between runs.\n");
        return sb.toString();
    }

    static double percentile(double[] sorted, int percent) {
        if (sorted == null || sorted.length == 0) return 0;
        if (sorted.length == 1) return sorted[0];
        double rank = percent / 100.0 * (sorted.length - 1);
        int low = (int) Math.floor(rank);
        int high = (int) Math.ceil(rank);
        double weight = rank - low;
        return sorted[low] * (1 - weight) + sorted[high] * weight;
    }

    static double jitter(double[] values) {
        if (values == null || values.length < 2) return 0;
        double sum = 0;
        for (int i = 1; i < values.length; i++) sum += Math.abs(values[i] - values[i - 1]);
        return sum / (values.length - 1);
    }

    public static String fmt(double value) {
        if (value < 0) return "unknown";
        return String.format(Locale.US, "%.1f", value);
    }

    /** Sort helper used by the UI for the timeline. */
    public static List<Double> timeline(Phase phase) {
        if (phase == null) return Collections.emptyList();
        List<Double> out = new ArrayList<>();
        for (double value : phase.rtts) out.add(value);
        return out;
    }
}
