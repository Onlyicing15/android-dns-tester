package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises the real UDP/TCP prober against loopback servers (no internet required). */
public class DnsProberLoopbackTest {

    private static final Resolver LOOPBACK =
            new Resolver("loopback", "127.0.0.1", "test", false);

    @Test
    public void udpProbeMeasuresAndParsesTheAnswer() throws Exception {
        final DatagramSocket server = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        server.setSoTimeout(4000);
        final AtomicReference<String> askedName = new AtomicReference<>();
        Thread responder = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] buffer = new byte[512];
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    server.receive(packet);
                    byte[] query = Arrays.copyOf(packet.getData(), packet.getLength());
                    DnsMessage.Parsed parsed = DnsMessage.parse(query);
                    askedName.set(parsed == null ? null : parsed.questionName);
                    byte[] reply = TestDns.replyToQuery(query, "203.0.113.7", 0);
                    server.send(new DatagramPacket(reply, reply.length, packet.getSocketAddress()));
                } catch (Exception ignored) {
                    // the assertion below reports the failure
                } finally {
                    server.close();
                }
            }
        });
        responder.start();

        DnsProber prober = new DnsProber(server.getLocalPort());
        ProbeOutcome outcome = prober.probe(LOOPBACK, "example.com", false,
                new BenchmarkConfig(false, 3, 1000, 1, false));

        assertTrue(outcome.ok);
        assertEquals("203.0.113.7", outcome.address);
        assertTrue(outcome.ms >= 0);
        assertEquals("example.com", askedName.get());
        responder.join(3000);
    }

    @Test
    public void timedUdpProbeUsesACacheBustedName() throws Exception {
        final DatagramSocket server = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        server.setSoTimeout(4000);
        final AtomicReference<String> askedName = new AtomicReference<>();
        Thread responder = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] buffer = new byte[512];
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    server.receive(packet);
                    byte[] query = Arrays.copyOf(packet.getData(), packet.getLength());
                    DnsMessage.Parsed parsed = DnsMessage.parse(query);
                    askedName.set(parsed == null ? null : parsed.questionName);
                    byte[] reply = TestDns.replyToQuery(query, "203.0.113.8", 0);
                    server.send(new DatagramPacket(reply, reply.length, packet.getSocketAddress()));
                } catch (Exception ignored) {
                    // handled by assertions
                } finally {
                    server.close();
                }
            }
        });
        responder.start();

        DnsProber prober = new DnsProber(server.getLocalPort());
        ProbeOutcome outcome = prober.probe(LOOPBACK, "example.com", true,
                new BenchmarkConfig(false, 3, 1000, 1, false));

        assertTrue(outcome.ok);
        assertNotNull(askedName.get());
        assertTrue(askedName.get().endsWith(".example.com"));
        assertFalse("example.com".equals(askedName.get()));
        responder.join(3000);
    }

    @Test
    public void silentServerIsReportedAsTimeout() throws Exception {
        DatagramSocket server = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        try {
            DnsProber prober = new DnsProber(server.getLocalPort());
            long start = System.nanoTime();
            ProbeOutcome outcome = prober.probe(LOOPBACK, "example.com", true,
                    new BenchmarkConfig(false, 3, 300, 1, false));
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            assertFalse(outcome.ok);
            assertEquals("timeout", outcome.error);
            assertTrue("prober returned before its timeout: " + elapsedMs, elapsedMs >= 250);
        } finally {
            server.close();
        }
    }

    @Test
    public void tcpProbeReadsALengthPrefixedReply() throws Exception {
        final ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        Thread responder = new Thread(new Runnable() {
            @Override
            public void run() {
                try (Socket socket = server.accept()) {
                    DataInputStream in = new DataInputStream(socket.getInputStream());
                    int length = in.readUnsignedShort();
                    byte[] query = new byte[length];
                    in.readFully(query);
                    byte[] reply = TestDns.replyToQuery(query, "198.51.100.9", 0);
                    DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                    out.writeShort(reply.length);
                    out.write(reply);
                    out.flush();
                } catch (Exception ignored) {
                    // handled by assertions
                } finally {
                    try {
                        server.close();
                    } catch (Exception ignored) {
                        // closed
                    }
                }
            }
        });
        responder.start();

        DnsProber prober = new DnsProber(server.getLocalPort());
        ProbeOutcome outcome = prober.probe(LOOPBACK, "example.com", false,
                new BenchmarkConfig(true, 3, 1000, 1, false));

        assertTrue(outcome.ok);
        assertEquals("198.51.100.9", outcome.address);
        responder.join(3000);
    }
}
