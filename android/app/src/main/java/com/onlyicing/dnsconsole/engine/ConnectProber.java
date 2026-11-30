package com.onlyicing.dnsconsole.engine;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * Measures how long it takes to open a TCP connection to a service endpoint.
 *
 * <p>The hostname is resolved through the platform resolver first and the clock starts
 * only afterwards, so this measures the network path to the endpoint and nothing else.
 * Sockets come from the run's {@link SocketProvider} so the endpoint test traverses the
 * same VPN/Direct path as the DNS samples.</p>
 */
public final class ConnectProber implements BenchmarkEngine.EdgeProber {

    @Override
    public EdgeResult probe(TargetService target, BenchmarkConfig config) {
        if (target.hosts.isEmpty()) {
            return EdgeResult.failed(target, "", "no hostname configured");
        }
        String host = target.primaryHost();
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (Exception e) {
            return EdgeResult.failed(target, host, "system resolve failed: " + DnsProber.shortMessage(e));
        }
        if (addresses == null || addresses.length == 0) {
            return EdgeResult.failed(target, host, "system resolve returned no address");
        }

        int attempts = Math.max(3, Math.min(config.samples, 8));
        List<Double> samples = new ArrayList<>();
        int failures = 0;
        String usedAddress = null;
        String lastError = null;

        for (int i = 0; i < attempts; i++) {
            double best = -1;
            String bestAddress = null;
            for (InetAddress address : addresses) {
                if (usedAddress != null && !usedAddress.equals(address.getHostAddress())) continue;
                Socket socket = null;
                try {
                    socket = config.sockets == null ? new Socket() : config.sockets.newTcpSocket();
                    socket.setTcpNoDelay(true);
                    long start = System.nanoTime();
                    socket.connect(new InetSocketAddress(address, target.port), config.timeoutMs);
                    best = (System.nanoTime() - start) / 1_000_000.0;
                    bestAddress = address.getHostAddress();
                } catch (Exception e) {
                    lastError = DnsProber.shortMessage(e);
                } finally {
                    if (socket != null) {
                        try {
                            socket.close();
                        } catch (Exception ignored) {
                            // nothing to release
                        }
                    }
                }
                if (best >= 0) break;
            }
            if (best >= 0) {
                usedAddress = bestAddress;
                samples.add(best);
            } else {
                failures++;
            }
            if (i + 1 < attempts) {
                try {
                    Thread.sleep(Math.max(config.gapMs, BenchmarkConfig.MIN_RESOLVER_INTERVAL_MS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return new EdgeResult(target.key, target.name, host, usedAddress, target.port,
                samples, failures, lastError);
    }
}
