package com.onlyicing.dnsconsole.engine;

import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Measures a plain TCP handshake to a resolver's port 53. This is a different number from
 * the DNS round trip: it is the cost of reaching the server, unaffected by the resolver's
 * own lookup work, and it is what the "Best TCP" ranking uses.
 */
public interface TcpHandshake {

    /** Median of three handshakes in milliseconds, or 0 when none succeeded. */
    double medianMillis(String address, int port, int timeoutMs);

    static TcpHandshake real() {
        return new TcpHandshake() {
            @Override
            public double medianMillis(String address, int port, int timeoutMs) {
                String ip = IpRange.normalizeAddress(address);
                if (ip == null) return 0;
                java.util.List<Double> values = new java.util.ArrayList<>();
                for (int i = 0; i < 3; i++) {
                    Socket socket = new Socket();
                    try {
                        long start = System.nanoTime();
                        socket.connect(new InetSocketAddress(ip, port), Math.max(120, timeoutMs));
                        values.add((System.nanoTime() - start) / 1_000_000.0);
                    } catch (Exception ignored) {
                        // A refused or filtered port simply contributes no sample.
                    } finally {
                        try {
                            socket.close();
                        } catch (Exception ignored) {
                            // already closed
                        }
                    }
                }
                return values.isEmpty() ? 0 : Stats.median(values);
            }
        };
    }
}
