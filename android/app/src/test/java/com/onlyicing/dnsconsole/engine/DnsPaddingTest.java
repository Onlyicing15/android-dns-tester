package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The MTU probe depends on the padded query staying a valid DNS question. */
public class DnsPaddingTest {

    @Test
    public void paddingReachesTheRequestedLengthAndKeepsTheQuestionValid() {
        byte[] query = DnsMessage.buildQuery(0x1234, "example.com", DnsMessage.TYPE_A, 1472);
        assertTrue("query should be at least the requested size, was " + query.length,
                query.length >= 1472);
        // ARCOUNT must announce the OPT record.
        assertEquals(1, ((query[10] & 0xFF) << 8) | (query[11] & 0xFF));
        DnsMessage.Parsed parsed = DnsMessage.parse(query);
        assertNotNull(parsed);
        assertEquals(1, parsed.questions);
        assertEquals("example.com", parsed.questionName);
        assertEquals(DnsMessage.TYPE_A, parsed.questionType);
        assertEquals(DnsMessage.CLASS_IN, parsed.questionClass);
    }

    @Test
    public void smallPaddingStillProducesAValidQuery() {
        byte[] query = DnsMessage.buildQuery(7, "a.example", DnsMessage.TYPE_A, 512);
        DnsMessage.Parsed parsed = DnsMessage.parse(query);
        assertNotNull(parsed);
        assertEquals("a.example", parsed.questionName);
        assertTrue(query.length >= 512);
    }

    @Test
    public void unpaddedQueryHasNoAdditionalRecord() {
        byte[] query = DnsMessage.buildQuery(9, "example.com", DnsMessage.TYPE_A);
        assertEquals(0, ((query[10] & 0xFF) << 8) | (query[11] & 0xFF));
        assertEquals(DnsProber.paddedQueryLength("example.com", 0), query.length);
    }
}
