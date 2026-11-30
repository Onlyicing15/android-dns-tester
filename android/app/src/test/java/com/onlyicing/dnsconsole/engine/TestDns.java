package com.onlyicing.dnsconsole.engine;

import java.io.ByteArrayOutputStream;

/** Builds valid DNS responses from a real query, for loopback and parser tests. */
final class TestDns {

    private TestDns() {}

    static byte[] replyToQuery(byte[] query, String address, int rcode) {
        int id = ((query[0] & 0xFF) << 8) | (query[1] & 0xFF);
        int end = questionEnd(query);
        ByteArrayOutputStream out = new ByteArrayOutputStream(64);
        out.write((id >> 8) & 0xFF);
        out.write(id & 0xFF);
        out.write(0x81);                 // QR + RD
        out.write(0x80 | (rcode & 0x0F)); // RA + RCODE
        out.write(0); out.write(1);       // QDCOUNT
        out.write(0); out.write(address == null ? 0 : 1); // ANCOUNT
        out.write(0); out.write(0);
        out.write(0); out.write(0);
        for (int i = 12; i < end; i++) out.write(query[i]);
        if (address != null) {
            out.write(0xC0); out.write(0x0C);  // name pointer to the question
            out.write(0); out.write(1);        // TYPE A
            out.write(0); out.write(1);        // CLASS IN
            out.write(0); out.write(0); out.write(0); out.write(60); // TTL
            out.write(0); out.write(4);        // RDLENGTH
            for (String part : address.split("\\.")) out.write(Integer.parseInt(part));
        }
        return out.toByteArray();
    }

    static byte[] response(int id, String name, int rcode, String address) {
        return replyToQuery(DnsMessage.buildQuery(id, name, DnsMessage.TYPE_A), address, rcode);
    }

    /** Offset just past the question (name + type + class). */
    static int questionEnd(byte[] query) {
        int offset = 12;
        while (query[offset] != 0) {
            offset += (query[offset] & 0xFF) + 1;
        }
        return offset + 1 + 4;
    }
}
