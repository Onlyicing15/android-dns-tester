package com.onlyicing.dnsconsole.engine;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PortUnreachableException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Sends one DNS question to one resolver and times the reply.
 *
 * <p>Timed samples use a random leading label so the resolver cannot answer from its
 * cache: the number reported is the cost of resolving a name it has not seen before.
 * A separate, untimed lookup of the real hostname verifies the resolver actually
 * returns an address for the target.</p>
 *
 * <p>Sockets are reused per worker thread, resolver and network path. Creating a fresh
 * UDP socket for every sample cost a syscall per query and exhausted ephemeral ports on
 * large runs; a reused socket is re-pointed at the resolver with {@code connect} and every
 * reply is still matched by transaction id and question before it is counted.</p>
 */
public final class DnsProber implements BenchmarkEngine.Prober, Abortable {

    public static final int DNS_PORT = 53;
    /** Upper bound of idle sockets cached per worker thread. */
    private static final int MAX_CACHED_PER_THREAD = 12;

    private final int port;
    /** Every socket this prober ever created, on any thread, so a stop can close them all. */
    private final Set<DatagramSocket> openSockets =
            Collections.synchronizedSet(new LinkedHashSet<DatagramSocket>());
    private final Set<Socket> openTcp =
            Collections.synchronizedSet(new LinkedHashSet<Socket>());
    private final Set<Map<String, DatagramSocket>> caches =
            Collections.synchronizedSet(new LinkedHashSet<Map<String, DatagramSocket>>());
    private volatile boolean aborted;
    private final ThreadLocal<LinkedHashMap<String, DatagramSocket>> cache =
            new ThreadLocal<LinkedHashMap<String, DatagramSocket>>() {
                @Override
                protected LinkedHashMap<String, DatagramSocket> initialValue() {
                    LinkedHashMap<String, DatagramSocket> map =
                            new LinkedHashMap<String, DatagramSocket>(8, 0.75f, true) {
                                @Override
                                protected boolean removeEldestEntry(Map.Entry<String, DatagramSocket> eldest) {
                                    if (size() > MAX_CACHED_PER_THREAD) {
                                        closeQuietly(eldest.getValue());
                                        openSockets.remove(eldest.getValue());
                                        return true;
                                    }
                                    return false;
                                }
                            };
                    caches.add(map);
                    return map;
                }
            };

    public DnsProber() {
        this(DNS_PORT);
    }

    /** Port is injectable so loopback tests can run without binding privileged port 53. */
    public DnsProber(int port) {
        this.port = port;
    }

    /**
     * Closes every cached socket on every worker thread. The previous implementation only
     * closed the calling thread's cache, which left worker sockets open after a stop.
     */
    public void closeAll() {
        synchronized (caches) {
            for (Map<String, DatagramSocket> map : new ArrayList<>(caches)) {
                for (DatagramSocket socket : new ArrayList<>(map.values())) closeQuietly(socket);
                map.clear();
            }
        }
        synchronized (openSockets) {
            for (DatagramSocket socket : new ArrayList<>(openSockets)) closeQuietly(socket);
            openSockets.clear();
        }
        synchronized (openTcp) {
            for (Socket socket : new ArrayList<>(openTcp)) closeQuietly(socket);
            openTcp.clear();
        }
    }

    @Override
    public void abort() {
        aborted = true;
        closeAll();
    }

    @Override
    public void reset() {
        aborted = false;
        closeAll();
    }

    @Override
    public ProbeOutcome probe(Resolver resolver, String host, boolean cacheBust, BenchmarkConfig config) {
        return probePadded(resolver, host, cacheBust, config, 0);
    }

    /**
     * One query with the request padded to at least {@code padToBytes} using the EDNS0
     * padding option. Used by the MTU diagnostics: a datagram larger than the path MTU
     * does not come back, which gives a real lower bound on the usable payload.
     */
    public ProbeOutcome probePadded(Resolver resolver, String host, boolean cacheBust,
                                    BenchmarkConfig config, int padToBytes) {
        if (aborted) return ProbeOutcome.connection("stopped by user");
        String name = cacheBust ? cacheBusted(host) : host;
        int timeout = config.timeoutMs;
        InetAddress server;
        try {
            server = InetAddress.getByName(stripBrackets(resolver.address));
        } catch (Exception e) {
            return ProbeOutcome.connection("cannot resolve resolver address: " + shortMessage(e));
        }
        try {
            return config.tcp
                    ? tcpQuery(server, name, timeout, config)
                    : udpQuery(server, name, timeout, config, padToBytes);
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

    private DatagramSocket socketFor(InetAddress server, SocketProvider provider) throws IOException {
        String key = server.getHostAddress() + "|" + port + "|"
                + (provider == null ? "default" : provider.label());
        LinkedHashMap<String, DatagramSocket> map = cache.get();
        if (aborted) throw new IOException("stopped by user");
        DatagramSocket existing = map.get(key);
        if (existing != null && !existing.isClosed() && existing.isConnected()) return existing;
        DatagramSocket socket = provider == null ? new DatagramSocket() : provider.newUdpSocket();
        socket.connect(server, port);
        map.put(key, socket);
        openSockets.add(socket);
        return socket;
    }

    private ProbeOutcome udpQuery(InetAddress server, String name, int timeoutMs,
                                 BenchmarkConfig config, int padToBytes) {
        int id = ThreadLocalRandom.current().nextInt(1, 0xFFFE);
        byte[] query = DnsMessage.buildQuery(id, name, DnsMessage.TYPE_A, padToBytes);
        try {
            DatagramSocket socket = socketFor(server, config.sockets);
            long start = System.nanoTime();
            socket.send(new DatagramPacket(query, query.length));
            long deadline = start + timeoutMs * 1_000_000L;
            byte[] buffer = new byte[4096];
            while (true) {
                long remainingNanos = deadline - System.nanoTime();
                if (remainingNanos <= 0) return ProbeOutcome.timeout();
                socket.setSoTimeout((int) Math.max(1, Math.min(timeoutMs, remainingNanos / 1_000_000L)));
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException e) {
                    return ProbeOutcome.timeout();
                }
                double ms = (System.nanoTime() - start) / 1_000_000.0;
                DnsMessage.Parsed parsed = DnsMessage.parse(
                        Arrays.copyOf(packet.getData(), packet.getLength()));
                if (parsed == null) return ProbeOutcome.invalid("malformed reply");
                if (!isAnswerTo(parsed, id, name)) continue;
                return evaluate(parsed, ms);
            }
        } catch (PortUnreachableException e) {
            return ProbeOutcome.connection("port unreachable");
        } catch (SocketTimeoutException e) {
            return ProbeOutcome.timeout();
        } catch (SocketException e) {
            return ProbeOutcome.connection(shortMessage(e));
        } catch (Exception e) {
            return ProbeOutcome.fail(shortMessage(e));
        }
    }

    private ProbeOutcome tcpQuery(InetAddress server, String name, int timeoutMs,
                                 BenchmarkConfig config) {
        int id = ThreadLocalRandom.current().nextInt(1, 0xFFFE);
        byte[] query = DnsMessage.buildQuery(id, name, DnsMessage.TYPE_A);
        Socket socket = null;
        try {
            if (aborted) return ProbeOutcome.connection("stopped by user");
            socket = config.sockets == null ? new Socket() : config.sockets.newTcpSocket();
            openTcp.add(socket);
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
            if (length <= 0 || length > 4096) return ProbeOutcome.invalid("malformed TCP DNS frame");
            byte[] reply = new byte[length];
            in.readFully(reply);
            double ms = (System.nanoTime() - start) / 1_000_000.0;
            DnsMessage.Parsed parsed = DnsMessage.parse(reply);
            if (parsed == null) return ProbeOutcome.invalid("malformed reply");
            if (!isAnswerTo(parsed, id, name)) return ProbeOutcome.invalid("unexpected reply");
            return evaluate(parsed, ms);
        } catch (SocketTimeoutException e) {
            return ProbeOutcome.timeout();
        } catch (SocketException e) {
            return ProbeOutcome.connection(shortMessage(e));
        } catch (Exception e) {
            return ProbeOutcome.fail(shortMessage(e));
        } finally {
            if (socket != null) {
                closeQuietly(socket);
                openTcp.remove(socket);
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
        if (parsed.truncated) return ProbeOutcome.invalid("truncated reply (TC)");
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

    private static void closeQuietly(java.io.Closeable closeable) {
        try {
            closeable.close();
        } catch (Exception ignored) {
            // already closed
        }
    }

    /** Sizes used by the MTU sweep, largest first. 1472 is the classic 1500-byte Ethernet payload. */
    public static final int[] MTU_PROBE_SIZES = {1472, 1400, 1280, 1232, 1100, 900, 512};

    /**
     * Probes one payload size. A reply proves the query reached the resolver and the reply
     * reached us; a timeout or a socket error proves it did not.
     */
    public SizeProbe probeSize(Resolver resolver, String host, int payloadBytes, int timeoutMs) {
        BenchmarkConfig config = new BenchmarkConfig(false, 3, timeoutMs, 1, false);
        ProbeOutcome outcome = probePadded(resolver, host, true, config, payloadBytes);
        int sent = DnsMessage.buildQuery(1, cacheBusted(host), DnsMessage.TYPE_A, payloadBytes).length;
        return new SizeProbe(sent, outcome.ok, outcome.ok ? "reply received" : outcome.kindLabel());
    }

    /** Result of one payload-size probe. */
    public static final class SizeProbe {
        public final int bytes;
        public final boolean replied;
        public final String detail;

        public SizeProbe(int bytes, boolean replied, String detail) {
            this.bytes = bytes;
            this.replied = replied;
            this.detail = detail;
        }

        public static SizeProbe unavailable(String reason) {
            return new SizeProbe(0, false, reason);
        }
    }

    /** Bytes the padded query actually occupies on the wire. */
    public static int paddedQueryLength(String host, int padToBytes) {
        return DnsMessage.buildQuery(1, host, DnsMessage.TYPE_A, padToBytes).length;
    }
}
