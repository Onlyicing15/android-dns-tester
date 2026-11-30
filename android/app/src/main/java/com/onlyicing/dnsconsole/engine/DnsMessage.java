package com.onlyicing.dnsconsole.engine;

import java.io.ByteArrayOutputStream;
import java.net.IDN;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal DNS wire-format encoder/decoder (RFC 1035) for A queries.
 *
 * <p>Only what a resolver benchmark needs: build one question, parse the answer section,
 * and reject anything that is not a response to the exact question we asked. No external
 * libraries, so it can be unit-tested on the JVM.</p>
 */
public final class DnsMessage {

    public static final int TYPE_A = 1;
    public static final int TYPE_AAAA = 28;
    public static final int TYPE_CNAME = 5;
    public static final int CLASS_IN = 1;

    public static final int RCODE_NOERROR = 0;
    public static final int RCODE_FORMERR = 1;
    public static final int RCODE_SERVFAIL = 2;
    public static final int RCODE_NXDOMAIN = 3;
    public static final int RCODE_NOTIMP = 4;
    public static final int RCODE_REFUSED = 5;

    private static final int MAX_NAME_LEN = 253;

    private DnsMessage() {}

    public static String rcodeName(int rcode) {
        switch (rcode) {
            case RCODE_NOERROR: return "NOERROR";
            case RCODE_FORMERR: return "FORMERR";
            case RCODE_SERVFAIL: return "SERVFAIL";
            case RCODE_NXDOMAIN: return "NXDOMAIN";
            case RCODE_NOTIMP: return "NOTIMP";
            case RCODE_REFUSED: return "REFUSED";
            default: return "RCODE " + rcode;
        }
    }

    /** Builds a single-question query with recursion desired. */
    public static byte[] buildQuery(int id, String host, int qType) {
        return buildQuery(id, host, qType, 0);
    }

    /**
     * Builds a query padded to at least {@code padToBytes} total length with the EDNS0
     * Padding option (RFC 7830). A resolver that does not understand the option still
     * parses the question; a datagram above the path MTU never arrives, which is what the
     * MTU diagnostics measure.
     */
    public static byte[] buildQuery(int id, String host, int qType, int padToBytes) {
        String ascii;
        try {
            ascii = IDN.toASCII(host);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("invalid hostname: " + host, e);
        }
        if (ascii.endsWith(".")) ascii = ascii.substring(0, ascii.length() - 1);
        if (ascii.isEmpty()) throw new IllegalArgumentException("empty hostname");

        ByteArrayOutputStream out = new ByteArrayOutputStream(64);
        out.write((id >> 8) & 0xFF);
        out.write(id & 0xFF);
        out.write(0x01); // RD
        out.write(0x00);
        out.write(0x00); out.write(0x01); // QDCOUNT
        out.write(0x00); out.write(0x00); // ANCOUNT
        out.write(0x00); out.write(0x00); // NSCOUNT
        out.write(0x00); out.write(padToBytes > 0 ? 1 : 0); // ARCOUNT (OPT record when padded)

        int total = 0;
        for (String label : ascii.split("\\.")) {
            byte[] bytes = label.getBytes(StandardCharsets.US_ASCII);
            if (bytes.length == 0 || bytes.length > 63) {
                throw new IllegalArgumentException("bad DNS label in " + host);
            }
            total += bytes.length + 1;
            if (total > MAX_NAME_LEN) throw new IllegalArgumentException("hostname too long: " + host);
            out.write(bytes.length);
            out.write(bytes, 0, bytes.length);
        }
        out.write(0);
        out.write((qType >> 8) & 0xFF);
        out.write(qType & 0xFF);
        out.write(0x00); out.write(CLASS_IN);
        if (padToBytes > 0) appendPadding(out, padToBytes);
        return out.toByteArray();
    }

    /** OPT RR: root name, type 41, 1232-byte UDP payload, one padding option of zero bytes. */
    private static void appendPadding(ByteArrayOutputStream out, int padToBytes) {
        // OPT RR header (11 bytes) + option header (4 bytes) before the padding itself.
        int overflow = out.size() + 11 + 4;
        int padding = Math.max(0, padToBytes - overflow);
        out.write(0);                       // root name
        out.write(0x00); out.write(41);     // TYPE OPT
        out.write(0x04); out.write(0xD0);   // CLASS = advertised UDP payload size (1232)
        out.write(0x00); out.write(0x00); out.write(0x00); out.write(0x00); // TTL
        int rdLength = 4 + padding;
        out.write((rdLength >> 8) & 0xFF);
        out.write(rdLength & 0xFF);
        out.write(0x00); out.write(12);     // option code: PADDING
        out.write(((padding) >> 8) & 0xFF);
        out.write(padding & 0xFF);
        for (int i = 0; i < padding; i++) out.write(0);
    }

    /** Returns null when the buffer is not a parseable DNS message. */
    public static Parsed parse(byte[] data) {
        if (data == null || data.length < 12) return null;
        Parsed p = new Parsed();
        p.id = u16(data, 0);
        p.flags = u16(data, 2);
        p.response = (p.flags & 0x8000) != 0;
        p.truncated = (p.flags & 0x0200) != 0;
        p.authoritative = (p.flags & 0x0400) != 0;
        p.rcode = p.flags & 0x000F;
        p.questions = u16(data, 4);
        p.answers = u16(data, 6);

        int off = 12;
        if (p.questions > 0) {
            Name name = readName(data, off);
            if (name == null) return null;
            off = name.next;
            if (off + 4 > data.length) return null;
            p.questionName = name.value;
            p.questionType = u16(data, off);
            p.questionClass = u16(data, off + 2);
            off += 4;
        }
        if (p.questions != 1) return p; // callers require exactly one question

        for (int i = 0; i < p.answers; i++) {
            Name owner = readName(data, off);
            if (owner == null) break;
            off = owner.next;
            if (off + 10 > data.length) break;
            int type = u16(data, off);
            int klass = u16(data, off + 2);
            int rdLength = u16(data, off + 8);
            off += 10;
            if (off + rdLength > data.length) break;
            if (klass == CLASS_IN) {
                if (type == TYPE_A && rdLength == 4) {
                    p.addresses.add((data[off] & 0xFF) + "." + (data[off + 1] & 0xFF) + "."
                            + (data[off + 2] & 0xFF) + "." + (data[off + 3] & 0xFF));
                } else if (type == TYPE_AAAA && rdLength == 16) {
                    byte[] raw = new byte[16];
                    System.arraycopy(data, off, raw, 0, 16);
                    try {
                        p.addresses.add(InetAddress.getByAddress(raw).getHostAddress());
                    } catch (Exception ignored) {
                        // malformed address; skip it rather than fail the whole reply
                    }
                }
            }
            if (type == TYPE_CNAME) {
                Name target = readName(data, off);
                if (target != null) p.cnames.add(target.value);
            }
            off += rdLength;
        }
        return p;
    }

    private static int u16(byte[] d, int off) {
        if (off < 0 || off + 1 >= d.length) return 0;
        return ((d[off] & 0xFF) << 8) | (d[off + 1] & 0xFF);
    }

    private static final class Name {
        final String value;
        final int next;

        Name(String value, int next) {
            this.value = value;
            this.next = next;
        }
    }

    /** Reads a (possibly compressed) name; null on any malformed input. */
    private static Name readName(byte[] data, int start) {
        StringBuilder sb = new StringBuilder();
        int off = start;
        int next = -1;
        int jumps = 0;
        while (true) {
            if (off < 0 || off >= data.length) return null;
            int len = data[off] & 0xFF;
            if (len == 0) {
                off++;
                break;
            }
            if ((len & 0xC0) == 0xC0) {
                if (off + 1 >= data.length) return null;
                int pointer = ((len & 0x3F) << 8) | (data[off + 1] & 0xFF);
                if (next < 0) next = off + 2;
                if (++jumps > 16 || pointer >= data.length) return null;
                off = pointer;
                continue;
            }
            if ((len & 0xC0) != 0) return null;
            if (off + 1 + len > data.length) return null;
            if (sb.length() > 0) sb.append('.');
            sb.append(new String(data, off + 1, len, StandardCharsets.US_ASCII));
            off += 1 + len;
            if (sb.length() > MAX_NAME_LEN) return null;
        }
        if (next < 0) next = off;
        return new Name(sb.toString(), next);
    }

    /** Decoded message; only the fields the benchmark uses. */
    public static final class Parsed {
        public int id;
        public int flags;
        public boolean response;
        public boolean truncated;
        public boolean authoritative;
        public int rcode;
        public int questions;
        public int answers;
        public String questionName;
        public int questionType;
        public int questionClass;
        public final List<String> addresses = new ArrayList<>();
        public final List<String> cnames = new ArrayList<>();

        public String firstAddress() {
            return addresses.isEmpty() ? null : addresses.get(0);
        }
    }
}
