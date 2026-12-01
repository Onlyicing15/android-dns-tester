package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class IpRangeTest {

    @Test
    public void parsesIpv4CidrWithHostBits() {
        IpRange range = IpRange.parse("10.0.0.0/24");
        assertNotNull(range);
        assertEquals(4, range.family);
        assertEquals("10.0.0.0", IpRange.toIp(4, range.start));
        assertEquals("10.0.0.255", IpRange.toIp(4, range.end));
        assertEquals(BigInteger.valueOf(256), range.size());
        assertTrue(range.contains("10.0.0.1"));
        assertFalse(range.contains("10.0.1.0"));
    }

    @Test
    public void parsesIpv4StartEndPairInEitherOrder() {
        IpRange range = IpRange.parse("192.168.1.20 - 192.168.1.10");
        assertNotNull(range);
        assertEquals("192.168.1.10", IpRange.toIp(4, range.start));
        assertEquals("192.168.1.20", IpRange.toIp(4, range.end));
        assertEquals("192.168.1.10-192.168.1.20", range.describe());
    }

    @Test
    public void parsesIpv6CidrAndCompressedAddress() {
        IpRange range = IpRange.parse("2001:db8::/32");
        assertNotNull(range);
        assertEquals(6, range.family);
        assertEquals("2001:db8::", IpRange.toIp(6, range.start));
        assertTrue(range.contains("2001:db8:1:2::5"));
        assertFalse(range.contains("2001:db9::1"));

        IpRange single = IpRange.parse("2606:4700:4700::1111");
        assertNotNull(single);
        assertEquals(single.start, single.end);
        assertEquals("2606:4700:4700::1111", single.describe());
    }

    @Test
    public void rejectsMalformedValues() {
        assertNull(IpRange.parse(""));
        assertNull(IpRange.parse("10.0.0.0/33"));
        assertNull(IpRange.parse("10.0.0.256"));
        assertNull(IpRange.parse("10.0.0.1-10.0.1"));
        assertNull(IpRange.parse(":::1"));
        assertNull(IpRange.parse("2001:db8::/129"));
        assertNull(IpRange.parse("not-an-ip/24"));
    }

    @Test
    public void samplingIsBoundedDistinctAndDeterministic() {
        IpRange range = IpRange.parse("203.0.113.0/24");
        assertNotNull(range);
        List<String> first = range.sample(50, 7L);
        List<String> second = range.sample(50, 7L);
        assertEquals(50, first.size());
        assertEquals(first, second);
        Set<String> unique = new HashSet<>(first);
        assertEquals("samples must not repeat", 50, unique.size());
        for (String address : first) assertTrue(range.contains(address));

        List<String> different = range.sample(50, 8L);
        assertFalse("a different seed explores different addresses", first.equals(different));
    }

    @Test
    public void samplingCannotExceedRangeSize() {
        IpRange range = IpRange.parse("198.51.100.10/30");
        assertNotNull(range);
        List<String> addresses = range.sample(100, 1L);
        assertEquals(4, addresses.size());
        assertEquals(4, new HashSet<>(addresses).size());
    }

    @Test
    public void hugeIpv6RangeIsSampledWithoutEnumeration() {
        IpRange range = IpRange.parse("2000::/3");
        assertNotNull(range);
        long start = System.nanoTime();
        List<String> addresses = range.sample(200, 3L);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertEquals(200, addresses.size());
        assertTrue("sampling a /3 must be instant, took " + elapsedMs + " ms", elapsedMs < 1000);
        for (String address : addresses) assertTrue(range.contains(address));
    }

    @Test
    public void normalizesAddressesForDeduplication() {
        assertEquals("2001:db8::1", IpRange.normalizeAddress("2001:0db8:0:0:0:0:0:1"));
        assertEquals("10.0.0.1", IpRange.normalizeAddress(" 10.0.0.1 "));
        assertNull(IpRange.normalizeAddress("example.com"));
    }
}
