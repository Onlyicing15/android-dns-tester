package com.onlyicing.dnsconsole.engine;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PortUnreachableException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Sends one DNS question to one resolver and times the reply.
 *
 * <p>Timed samples use a random leading label so the resolver cannot answer from its
 * cache: the number reported is the cost of resolving a name it has not seen before.
 * A separate, untimed lookup of the real hostname verifies the resolver actually
 * returns an address for the target.</p>
 */
public final class DnsProber implements BenchmarkEngine.Prober {

    public static final int DNS_PORT = 53;

    private final int port;

    public DnsProber() {
        this(DNS_PORT);
    }

    /** Port is injectable so loopback tests can run without binding privileged port 53. */
    public DnsProber(int port) {
        this.port = port;
    }

    @Override
    public ProbeOutcome probe(Resolver resolver, String host, boolean cacheBust, BenchmarkConfig config) {
        String name = cacheBust ? cacheBusted(host) : host;
        int timeout = config.timeoutMs;
        InetAddress server;
        try {
            server = InetAddress.getByName(stripBrackets(resolver.address));
        } catch (Exception e) {
            return ProbeOutcome.fail("cannot resolve resolver address: " + shortMessage(e));
        }
        try {
            return config.tcp ? tcpQuery(server, name, timeout) : udpQuery(server, name, timeout);
        } catch (Exception e) {
            return ProbeOutcome.fail(shortMessage(e));
        }
    }

    private static String stripBrackets(String address) {
        String a = address == null ? "" : address.trim();
        if (a.startsWith("[") && a.endsWith("]")) a = a.substring(1, a.length() - 1);
        return a;
    }

    /** Prefixes a random, syntactically valid label so the name is guaranteed to be uncached. */
    static String cacheBusted(String host) {
        String clean = host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
        String label = "q" + Long.toHexString(ThreadLocalRandom.current().nextLong() & 0xFFFFFFFFFFL);
        String name = label + "." + clean;
        return name.length() <= 250 ? name : clean;
    }

    private ProbeOutcome udpQuery(InetAddress server, String name, int timeoutMs) {
        int id = ThreadLocalRandom.current().nextInt(1, 0xFFFE);
        byte[] query = DnsMessage.buildQuery(id, name, DnsMessage.TYPE_A);
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.connect(server, port);
            socket.setSoTimeout(timeoutMs);
            byte[] buffer = new byte[1500];
            long start = System.nanoTime();
            socket.send(new DatagramPacket(query, query.length));
            long deadline = start + timeoutMs * 1_000_000L;
            while (true) {
                long remainingMs = (deadline - System.nanoTime()) / 1_000_000L;
                if (remainingMs <= 0) return ProbeOutcome.fail("timeout");
                socket.setSoTimeout((int) Math.min(remainingMs, timeoutMs));
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException e) {
                    return ProbeOutcome.fail("timeout");
                }
                double ms = (System.nanoTime() - start) / 1_000_000.0;
                DnsMessage.Parsed parsed = DnsMessage.parse(
                        Arrays.copyOf(packet.getData(), packet.getLength()));
                if (!isAnswerTo(parsed, id, name)) continue;
                return evaluate(parsed, ms);
            }
        } catch (PortUnreachableException e) {
            return ProbeOutcome.fail("port unreachable");
        } catch (SocketTimeoutException e) {
            return ProbeOutcome.fail("timeout");
        } catch (SocketException e) {
            return ProbeOutcome.fail(shortMessage(e));
        } catch (Exception e) {
            return ProbeOutcome.fail(shortMessage(e));
        } finally {
            if (socket != null) socket.close();
        }
    }

    private ProbeOutcome tcpQuery(InetAddress server, String name, int timeoutMs) {
        int id = ThreadLocalRandom.current().nextInt(1, 0xFFFE);
        byte[] query = DnsMessage.buildQuery(id, name, DnsMessage.TYPE_A);
        Socket socket = new Socket();
        try {
            socket.setTcpNoDelay(true);
            long start = System.nanoTime();
            socket.connect(new InetSocketAddress(server, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.writeShort(query.length);
            out.write(query);
            out.flush();
            DataInputStream in = new DataInputStream(socket.getInputStream());
            int length = in.readUnsignedShort();
            if (length <= 0 || length > 4096) return ProbeOutcome.fail("malformed TCP DNS frame");
            byte[] reply = new byte[length];
            in.readFully(reply);
            double ms = (System.nanoTime() - start) / 1_000_000.0;
            DnsMessage.Parsed parsed = DnsMessage.parse(reply);
            if (!isAnswerTo(parsed, id, name)) return ProbeOutcome.fail("unexpected reply");
            return evaluate(parsed, ms);
        } catch (SocketTimeoutException e) {
            return ProbeOutcome.fail("timeout");
        } catch (SocketException e) {
            return ProbeOutcome.fail(shortMessage(e));
        } catch (Exception e) {
            return ProbeOutcome.fail(shortMessage(e));
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
                // already closed
            }
        }
    }

    /** A reply counts only if it is a response carrying our exact question. */
    static boolean isAnswerTo(DnsMessage.Parsed parsed, int id, String name) {
        return parsed != null
                && parsed.response
                && parsed.id == id
                && parsed.questions == 1
                && parsed.questionName != null
                && parsed.questionName.equalsIgnoreCase(name)
                && parsed.questionType == DnsMessage.TYPE_A
                && parsed.questionClass == DnsMessage.CLASS_IN;
    }

    static ProbeOutcome evaluate(DnsMessage.Parsed parsed, double ms) {
        if (parsed.truncated) return ProbeOutcome.fail(parsed.rcode, "truncated reply (TC)");
        if (parsed.rcode == DnsMessage.RCODE_NOERROR) {
            return ProbeOutcome.ok(ms, parsed.firstAddress(), parsed.rcode);
        }
        if (parsed.rcode == DnsMessage.RCODE_NXDOMAIN) {
            // A real, authoritative "no such name" reply: valid for response timing,
            // but it can never satisfy the target verification.
            return ProbeOutcome.ok(ms, null, parsed.rcode);
        }
        return ProbeOutcome.fail(parsed.rcode, DnsMessage.rcodeName(parsed.rcode));
    }

    static String shortMessage(Throwable t) {
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) msg = t.getClass().getSimpleName();
        return msg;
    }
}
