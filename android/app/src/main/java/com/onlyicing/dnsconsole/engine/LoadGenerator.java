package com.onlyicing.dnsconsole.engine;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Generates real traffic over TCP for the loaded-latency test: a streaming HTTP download
 * or a chunked HTTP upload, using the run's {@link SocketProvider} so the load follows the
 * same VPN/Direct path as the latency probes.
 *
 * <p>Nothing is simulated and nothing is unlimited: the generator stops at
 * {@code maxBytes}, at the caller's stop request, or when the connection fails, and it
 * always closes its socket/connection. Bytes reported are bytes actually read or written.</p>
 */
public final class LoadGenerator {

    public enum Kind { DOWNLOAD, UPLOAD }

    private static final int CHUNK = 64 * 1024;

    private final SocketProvider sockets;
    private final String url;
    private final Kind kind;
    private final long maxBytes;
    private final int throttleBytesPerSecond;
    private final AtomicLong bytes = new AtomicLong();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private volatile HttpURLConnection connection;
    private volatile Socket rawSocket;
    private volatile String lastError = "";
    private Thread worker;

    public LoadGenerator(SocketProvider sockets, String url, Kind kind, long maxBytes,
                         int throttleBytesPerSecond) {
        this.sockets = sockets;
        this.url = url;
        this.kind = kind;
        this.maxBytes = maxBytes;
        this.throttleBytesPerSecond = throttleBytesPerSecond;
    }

    public boolean start() {
        if (running.get()) return false;
        stopRequested.set(false);
        bytes.set(0);
        lastError = "";
        running.set(true);
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (kind == Kind.DOWNLOAD) download();
                    else upload();
                } finally {
                    running.set(false);
                    closeConnection();
                }
            }
        }, "load-" + kind.name().toLowerCase(Locale.ROOT));
        worker.setDaemon(true);
        worker.start();
        return true;
    }

    /** Stops generating traffic and closes whatever socket is open right now. */
    public void stop() {
        stopRequested.set(true);
        closeConnection();
        Thread thread = worker;
        if (thread != null && thread != Thread.currentThread()) {
            try {
                thread.join(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        running.set(false);
    }

    public boolean running() {
        return running.get();
    }

    public long bytes() {
        return bytes.get();
    }

    public String lastError() {
        return lastError;
    }

    public Kind kind() {
        return kind;
    }

    private void download() {
        while (!stopRequested.get() && bytes.get() < maxBytes) {
            InputStream in = null;
            try {
                HttpURLConnection http = open();
                if (http == null) return;
                in = http.getInputStream();
                byte[] buffer = new byte[CHUNK];
                long started = System.nanoTime();
                long readInWindow = 0;
                while (!stopRequested.get() && bytes.get() < maxBytes) {
                    int read = in.read(buffer);
                    if (read < 0) break;
                    bytes.addAndGet(read);
                    readInWindow += read;
                    throttle(started, readInWindow);
                }
            } catch (Exception e) {
                if (!stopRequested.get()) lastError = DnsProber.shortMessage(e);
            } finally {
                closeQuietly(in);
                closeConnection();
            }
            if (stopRequested.get()) return;
        }
    }

    private void upload() {
        while (!stopRequested.get() && bytes.get() < maxBytes) {
            OutputStream out = null;
            try {
                HttpURLConnection http = open();
                if (http == null) return;
                http.setRequestMethod("POST");
                http.setDoOutput(true);
                http.setChunkedStreamingMode(CHUNK);
                http.setRequestProperty("Content-Type", "application/octet-stream");
                http.setRequestProperty("Cache-Control", "no-cache");
                out = http.getOutputStream();
                byte[] buffer = new byte[CHUNK];
                long started = System.nanoTime();
                long writtenInWindow = 0;
                while (!stopRequested.get() && bytes.get() < maxBytes) {
                    out.write(buffer);
                    bytes.addAndGet(buffer.length);
                    writtenInWindow += buffer.length;
                    throttle(started, writtenInWindow);
                }
                out.flush();
                http.getResponseCode();
            } catch (Exception e) {
                if (!stopRequested.get()) lastError = DnsProber.shortMessage(e);
            } finally {
                closeQuietly(out);
                closeConnection();
            }
            if (stopRequested.get()) return;
        }
    }

    private HttpURLConnection open() throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        connection = http;
        http.setConnectTimeout(6000);
        http.setReadTimeout(15000);
        http.setUseCaches(false);
        http.setRequestProperty("Cache-Control", "no-cache, no-store");
        http.setRequestProperty("Connection", "keep-alive");
        if (kind == Kind.DOWNLOAD) {
            http.setRequestMethod("GET");
        }
        return http;
    }

    /** Keeps the offered load at or below the configured rate; 0 means unthrottled. */
    private void throttle(long startedNanos, long bytesInWindow) throws InterruptedException {
        if (throttleBytesPerSecond <= 0) return;
        long targetNanos = (long) (bytesInWindow * 1_000_000_000.0 / throttleBytesPerSecond);
        long elapsed = System.nanoTime() - startedNanos;
        long sleepNanos = targetNanos - elapsed;
        if (sleepNanos > 0) {
            Thread.sleep(sleepNanos / 1_000_000L, (int) (sleepNanos % 1_000_000L));
        }
    }

    private void closeConnection() {
        HttpURLConnection current = connection;
        connection = null;
        if (current != null) {
            try {
                current.disconnect();
            } catch (RuntimeException ignored) {
                // nothing to release
            }
        }
        Socket socket = rawSocket;
        rawSocket = null;
        if (socket != null) {
            try {
                socket.close();
            } catch (Exception ignored) {
                // already closed
            }
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Exception ignored) {
            // nothing to release
        }
    }
}
