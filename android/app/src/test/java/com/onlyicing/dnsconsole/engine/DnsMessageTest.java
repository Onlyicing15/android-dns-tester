package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DnsMessageTest {

    @Test
    public void buildsAWellFormedSingleQuestionQuery() {
        byte[] query = DnsMessage.buildQuery(0x1234, "www.example.com", DnsMessage.TYPE_A);
        assertEquals(0x12, query[0]);
        assertEquals(0x34, query[1]);
        assertEquals(0x01, query[2]); // RD
        assertEquals(1, query[5]);    // QDCOUNT
        assertEquals(12 + 17 + 4, query.length);

        DnsMessage.Parsed parsed = DnsMessage.parse(query);
        assertNotNull(parsed);
        assertEquals("www.example.com", parsed.questionName);
        assertEquals(DnsMessage.TYPE_A, parsed.questionType);
        assertEquals(DnsMessage.CLASS_IN, parsed.questionClass);
        assertFalse(parsed.response);
    }

    @Test
    public void parsesAnAddressThroughACompressionPointer() {
        byte[] reply = TestDns.response(0x1234, "www.example.com",
                DnsMessage.RCODE_NOERROR, "93.184.216.34");
        DnsMessage.Parsed parsed = DnsMessage.parse(reply);
        assertNotNull(parsed);
        assertTrue(parsed.response);
        assertEquals(0x1234, parsed.id);
        assertEquals(DnsMessage.RCODE_NOERROR, parsed.rcode);
        assertEquals("www.example.com", parsed.questionName);
        assertEquals("93.184.216.34", parsed.firstAddress());
    }

    @Test
    public void parsesNxdomainWithoutAnAddress() {
        byte[] reply = TestDns.response(7, "missing.example", DnsMessage.RCODE_NXDOMAIN, null);
        DnsMessage.Parsed parsed = DnsMessage.parse(reply);
        assertNotNull(parsed);
        assertEquals(DnsMessage.RCODE_NXDOMAIN, parsed.rcode);
        assertNull(parsed.firstAddress());
        assertEquals("NXDOMAIN", DnsMessage.rcodeName(parsed.rcode));
    }

    @Test
    public void rejectsShortAndMalformedBuffers() {
        assertNull(DnsMessage.parse(null));
        assertNull(DnsMessage.parse(new byte[0]));
        assertNull(DnsMessage.parse(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11}));
        byte[] broken = TestDns.response(1, "example.com", 0, "1.2.3.4");
        broken[12] = 0x3F; // impossible label length
        assertNull(DnsMessage.parse(broken));
    }

    @Test
    public void rejectsNamesThatAreNotTheQuestionWeAsked() {
        byte[] reply = TestDns.response(0x2222, "example.com", 0, "1.2.3.4");
        DnsMessage.Parsed parsed = DnsMessage.parse(reply);
        assertNotNull(parsed);
        assertTrue(DnsProber.isAnswerTo(parsed, 0x2222, "example.com"));
        assertFalse(DnsProber.isAnswerTo(parsed, 0x3333, "example.com"));   // wrong transaction id
        assertFalse(DnsProber.isAnswerTo(parsed, 0x2222, "other.example")); // wrong question
    }

    @Test
    public void cacheBustedNamesKeepTheTargetSuffix() {
        String name = DnsProber.cacheBusted("www.example.com");
        assertTrue(name.startsWith("q"));
        assertTrue(name.endsWith(".www.example.com"));
        assertTrue(name.length() > "www.example.com".length());
    }

    @Test
    public void truncatedRepliesAreFailuresNotSamples() {
        byte[] reply = TestDns.response(9, "example.com", 0, "1.2.3.4");
        reply[2] = (byte) (reply[2] | 0x02); // set TC
        DnsMessage.Parsed parsed = DnsMessage.parse(reply);
        assertNotNull(parsed);
        assertTrue(parsed.truncated);
        ProbeOutcome outcome = DnsProber.evaluate(parsed, 12.0);
        assertFalse(outcome.ok);
    }
}
