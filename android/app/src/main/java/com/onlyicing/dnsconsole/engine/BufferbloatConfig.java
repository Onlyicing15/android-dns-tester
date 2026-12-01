package com.onlyicing.dnsconsole.engine;

import java.util.Locale;

/**
 * What the loaded-latency test is allowed to do. Duration and byte budgets are explicit:
 * the test saturates the link on purpose (that is the only way to see bufferbloat), so the
 * only honest way to bound it is a hard byte cap per direction plus a time cap, both shown
 * to the user before the run starts.
 */
public final class BufferbloatConfig {

    /** Cloudflare's public speed endpoints; replaceable so no provider is hard-wired. */
    public static final String DEFAULT_DOWNLOAD_URL = "https://speed.cloudflare.com/__down?bytes=25000000";
    public static final String DEFAULT_UPLOAD_URL = "https://speed.cloudflare.com/__up";

    public final int idleMs;
    public final int phaseMs;
    public final int warmupMs;
    public final int probeIntervalMs;
    public final int probeTimeoutMs;
    public final long maxDownloadBytes;
    public final long maxUploadBytes;
    public final int throttleBytesPerSecond;
    public final boolean combinedPhase;
    public final String downloadUrl;
    public final String uploadUrl;
    public final String probeHost;
    public final int probePort;
    public final SocketProvider sockets;

    public BufferbloatConfig(int idleMs, int phaseMs, int warmupMs, int probeIntervalMs,
                             int probeTimeoutMs, long maxDownloadBytes, long maxUploadBytes,
                             int throttleBytesPerSecond, boolean combinedPhase,
                             String downloadUrl, String uploadUrl, String probeHost,
                             int probePort, SocketProvider sockets) {
        this.idleMs = Math.max(1000, idleMs);
        this.phaseMs = Math.max(1000, phaseMs);
        this.warmupMs = Math.max(0, warmupMs);
        this.probeIntervalMs = Math.max(100, probeIntervalMs);
        this.probeTimeoutMs = Math.max(200, probeTimeoutMs);
        this.maxDownloadBytes = Math.max(0, maxDownloadBytes);
        this.maxUploadBytes = Math.max(0, maxUploadBytes);
        this.throttleBytesPerSecond = Math.max(0, throttleBytesPerSecond);
        this.combinedPhase = combinedPhase;
        this.downloadUrl = downloadUrl == null || downloadUrl.isEmpty()
                ? DEFAULT_DOWNLOAD_URL : downloadUrl;
        this.uploadUrl = uploadUrl == null || uploadUrl.isEmpty()
                ? DEFAULT_UPLOAD_URL : uploadUrl;
        this.probeHost = probeHost == null ? "" : probeHost;
        this.probePort = probePort <= 0 ? 443 : probePort;
        this.sockets = sockets;
    }

    /** Six-second phases, 25 MB down / 10 MB up, all four phases. */
    public static BufferbloatConfig defaults(String probeHost, int probePort,
                                             SocketProvider sockets) {
        return new BufferbloatConfig(6000, 6000, 1500, 250, 1500,
                25L * 1000 * 1000, 10L * 1000 * 1000, 0, true,
                DEFAULT_DOWNLOAD_URL, DEFAULT_UPLOAD_URL, probeHost, probePort, sockets);
    }

    public BufferbloatConfig withDuration(int idleMs, int phaseMs, int warmupMs) {
        return new BufferbloatConfig(idleMs, phaseMs, warmupMs, probeIntervalMs, probeTimeoutMs,
                maxDownloadBytes, maxUploadBytes, throttleBytesPerSecond, combinedPhase,
                downloadUrl, uploadUrl, probeHost, probePort, sockets);
    }

    public BufferbloatConfig withBudgets(long down, long up) {
        return new BufferbloatConfig(idleMs, phaseMs, warmupMs, probeIntervalMs, probeTimeoutMs,
                down, up, throttleBytesPerSecond, combinedPhase, downloadUrl, uploadUrl,
                probeHost, probePort, sockets);
    }

    public BufferbloatConfig withEndpoints(String download, String upload) {
        return new BufferbloatConfig(idleMs, phaseMs, warmupMs, probeIntervalMs, probeTimeoutMs,
                maxDownloadBytes, maxUploadBytes, throttleBytesPerSecond, combinedPhase,
                download, upload, probeHost, probePort, sockets);
    }

    public BufferbloatConfig withProbe(String host, int port) {
        return new BufferbloatConfig(idleMs, phaseMs, warmupMs, probeIntervalMs, probeTimeoutMs,
                maxDownloadBytes, maxUploadBytes, throttleBytesPerSecond, combinedPhase,
                downloadUrl, uploadUrl, host, port, sockets);
    }

    /** Human traffic estimate for the confirmation prompt. */
    public String trafficEstimate() {
        double down = maxDownloadBytes / (1024.0 * 1024.0);
        double up = maxUploadBytes / (1024.0 * 1024.0);
        int phases = combinedPhase ? 3 : 2;
        return String.format(Locale.US,
                "up to %.0f MB down + %.0f MB up across %d load phases (~%.0fs per phase)",
                down * phases, up * phases, phases, phaseMs / 1000.0);
    }

    public int estimatedDurationMs() {
        int phases = combinedPhase ? 3 : 2;
        return idleMs + phases * (warmupMs + phaseMs + 400);
    }
}
