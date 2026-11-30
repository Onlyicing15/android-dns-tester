package com.onlyicing.dnsconsole.engine;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketAddress;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Loopback DNS server with a configurable response delay. Real resolvers answer in tens of
 * milliseconds; a zero-latency fake would hide the fixed sleeps the old scheduler paid, so
 * the benchmark comparison runs against this instead.
 */
final class LatencyDnsServer implements AutoCloseable {

    private final DatagramSocket socket;
    private final ExecutorService workers;
    private final int delayMs;
    private final Thread loop;

    LatencyDnsServer(int delayMs) throws Exception {
        this("127.0.0.1", 0, delayMs);
    }

    LatencyDnsServer(String bindAddress, int port, int delayMs) throws Exception {
        this.delayMs = delayMs;
        this.socket = new DatagramSocket(port, InetAddress.getByName(bindAddress));
        final DatagramSocket server = socket;
        this.workers = Executors.newFixedThreadPool(16, new ThreadFactory() {
            private int next;

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "latency-dns-" + (++next));
                t.setDaemon(true);
                return t;
            }
        });
        this.loop = new Thread(new Runnable() {
            @Override
            public void run() {
                serve(server);
            }
        }, "latency-dns-loop");
        loop.setDaemon(true);
        loop.start();
    }

    private void serve(DatagramSocket server) {
        while (!server.isClosed()) {
            try {
                byte[] buffer = new byte[4096];
                final DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                server.receive(packet);
                final byte[] query = Arrays.copyOf(packet.getData(), packet.getLength());
                final SocketAddress replyTo = packet.getSocketAddress();
                workers.submit(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            if (delayMs > 0) Thread.sleep(delayMs);
                            byte[] reply = TestDns.replyToQuery(query, "203.0.113.9",
                                    DnsMessage.RCODE_NOERROR);
                            server.send(new DatagramPacket(reply, reply.length, replyTo));
                        } catch (Exception ignored) {
                            // server shutting down
                        }
                    }
                });
            } catch (Exception e) {
                return;
            }
        }
    }

    int port() {
        return socket.getLocalPort();
    }

    @Override
    public void close() {
        socket.close();
        workers.shutdownNow();
    }
}
