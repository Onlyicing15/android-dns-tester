package com.onlyicing.dnsconsole.engine;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Repeated TCP handshake probes in the background. The connect time is the latency sample;
 * it is independent of DNS lookups and of the load generator's sockets, so a stalled
 * handshake is a real queueing signal rather than a scheduling artefact.
 */
public final class LatencySampler {

    /** One probe. {@code ok=false} records a timeout or a refused/failed connection. */
    public static final class Sample {
        public final long atMs;
        public final double rtt;
        public final boolean ok;
        public final String error;

        Sample(long atMs, double rtt, boolean ok, String error) {
            this.atMs = atMs;
            this.rtt = rtt;
            this.ok = ok;
            this.error = error == null ? "" : error;
        }
    }

    private final String host;
    private final int port;
    private final int intervalMs;
    private final int timeoutMs;
    private final SocketProvider sockets;
    private final List<Sample> samples = Collections.synchronizedList(new ArrayList<Sample>());
    private volatile boolean stopping;
    private Thread worker;
    private long startedAt;

    public LatencySampler(String host, int port, int intervalMs, int timeoutMs,
                          SocketProvider sockets) {
        this.host = host == null ? "" : host;
        this.port = port;
        this.intervalMs = Math.max(50, intervalMs);
        this.timeoutMs = Math.max(150, timeoutMs);
        this.sockets = sockets;
    }

    public void start() {
        stopping = false;
        startedAt = System.currentTimeMillis();
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!stopping) {
                    long tick = System.currentTimeMillis();
                    Sample sample = probe();
                    samples.add(sample);
                    long spent = System.currentTimeMillis() - tick;
                    long sleep = intervalMs - spent;
                    if (sleep > 0) {
                        try {
                            Thread.sleep(sleep);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }
            }
        }, "latency-sampler");
        worker.setDaemon(true);
        worker.start();
    }

    private Sample probe() {
        if (host.isEmpty()) {
            return new Sample(System.currentTimeMillis(), 0, false, "no probe host configured");
        }
        Socket socket = null;
        long start = System.nanoTime();
        try {
            socket = sockets == null ? new Socket() : sockets.newTcpSocket();
            socket.setTcpNoDelay(true);
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            double rtt = (System.nanoTime() - start) / 1_000_000.0;
            return new Sample(System.currentTimeMillis(), rtt, true, "");
        } catch (Exception e) {
            return new Sample(System.currentTimeMillis(), 0, false, DnsProber.shortMessage(e));
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Exception ignored) {
                    // already closed
                }
            }
        }
    }

    /** Stops sampling; the caller decides what the collected samples mean. */
    public void stop() {
        stopping = true;
        Thread thread = worker;
        if (thread != null) {
            try {
                thread.join(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public boolean running() {
        return worker != null && worker.isAlive();
    }

    /** Snapshot of everything sampled so far, in order. */
    public List<Sample> samples() {
        synchronized (samples) {
            return new ArrayList<>(samples);
        }
    }

    public long startedAt() {
        return startedAt;
    }

    /** Convenience for the analyzer: only successful RTTs. */
    public static double[] rtts(List<Sample> all) {
        List<Double> values = new ArrayList<>();
        for (Sample sample : all) {
            if (sample.ok) values.add(sample.rtt);
        }
        double[] out = new double[values.size()];
        for (int i = 0; i < out.length; i++) out[i] = values.get(i);
        return out;
    }

    public static int failures(List<Sample> all) {
        int count = 0;
        for (Sample sample : all) {
            if (!sample.ok) count++;
        }
        return count;
    }
}
