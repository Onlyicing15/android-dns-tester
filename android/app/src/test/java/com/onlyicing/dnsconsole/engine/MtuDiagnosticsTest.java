package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class MtuDiagnosticsTest {

    private static final int[] SIZES = {1472, 1400, 1280, 1232, 900};

    private static MtuDiagnostics.SizeProbe replyingUpTo(final int limit, final List<Integer> sent) {
        return new MtuDiagnostics.SizeProbe() {
            @Override
            public DnsProber.SizeProbe probe(int bytes) {
                sent.add(bytes);
                boolean replied = bytes <= limit;
                return new DnsProber.SizeProbe(bytes, replied, replied ? "reply received" : "timeout");
            }
        };
    }

    @Test
    public void reportsTheLargestAnsweredSizeAsALowerBound() {
        List<Integer> sent = new ArrayList<>();
        MtuDiagnostics.Result result = MtuDiagnostics.measure("VPN · tun0", "1.1.1.1", "IPv4",
                1500, "LinkProperties", replyingUpTo(1400, sent), SIZES);
        assertEquals(1400, result.pathMtuLowerBound);
        assertEquals(MtuDiagnostics.Confidence.ESTIMATED, result.pathConfidence);
        // Local MTU is measured, path is a lower bound: the effective value is the smaller one.
        assertEquals(1400, result.effectiveMtu());
        assertEquals(MtuDiagnostics.Confidence.MEASURED, result.effectiveConfidence());
        assertEquals(2, sent.size());
        assertEquals(Integer.valueOf(1472), sent.get(0));
        assertEquals("≥ 1400 bytes", result.pathText());
        assertTrue(result.note.contains("lower bound"));
    }

    @Test
    public void noReplyLeavesPathMtuUnknownWithAReasonInsteadOfANumber() {
        List<Integer> sent = new ArrayList<>();
        MtuDiagnostics.Result result = MtuDiagnostics.measure("VPN · tun0", "1.1.1.1", "IPv4",
                1500, "LinkProperties", replyingUpTo(-1, sent), SIZES);
        assertEquals(0, result.pathMtuLowerBound);
        assertEquals(MtuDiagnostics.Confidence.UNKNOWN, result.pathConfidence);
        assertEquals("Unknown", result.pathText());
        // The local MTU is still measured and reported; no path value is invented.
        assertEquals(1500, result.effectiveMtu());
        assertEquals(5, sent.size());
        assertTrue(result.note.contains("no MTU value is claimed")
                || result.note.contains("No reply"));
    }

    @Test
    public void unknownLocalMtuAndNoProbeRepliesStayFullyUnknown() {
        MtuDiagnostics.Result result = MtuDiagnostics.measure("VPN", "1.1.1.1", "IPv4", 0, "",
                replyingUpTo(-1, new ArrayList<Integer>()), SIZES);
        assertEquals(MtuDiagnostics.Confidence.UNKNOWN, result.effectiveConfidence());
        assertEquals(0, result.effectiveMtu());
        assertEquals("Unknown", result.localText());
    }

    @Test
    public void probesNeverExceedTheLocalMtu() {
        List<Integer> sent = new ArrayList<>();
        MtuDiagnostics.Result result = MtuDiagnostics.measure("VPN", "1.1.1.1", "IPv4", 1280,
                "NetworkInterface", replyingUpTo(2000, sent), SIZES);
        for (int size : sent) assertTrue("probe " + size + " exceeded the local MTU", size <= 1280);
        assertEquals(1280, result.pathMtuLowerBound);
    }

    @Test
    public void vpnOverheadIsOnlyClaimedWhenBothValuesExist() {
        MtuDiagnostics.Result vpn = MtuDiagnostics.measure("VPN", "1.1.1.1", "IPv4", 1280,
                "LinkProperties", replyingUpTo(1280, new ArrayList<Integer>()), SIZES);
        MtuDiagnostics.Result direct = MtuDiagnostics.measure("DIRECT", "1.1.1.1", "IPv4", 1500,
                "LinkProperties", replyingUpTo(1472, new ArrayList<Integer>()), SIZES);
        // Direct reports 1472 because that is the largest size the sweep actually answered,
        // even though the interface MTU is 1500: the effective value is the probe bound.
        assertEquals(1472, direct.effectiveMtu());
        assertEquals(Integer.valueOf(192), MtuDiagnostics.vpnOverhead(vpn, direct));
        assertTrue(MtuDiagnostics.overheadNote(vpn, direct).contains("192 bytes less payload"));

        MtuDiagnostics.Result unknown = MtuDiagnostics.unknown("VPN", "1.1.1.1", "blocked");
        assertNull(MtuDiagnostics.vpnOverhead(unknown, direct));
        assertTrue(MtuDiagnostics.overheadNote(unknown, direct).contains("no comparison is claimed"));
    }

    @Test
    public void ipv6AddressesAreDetected() {
        assertEquals("IPv4", MtuDiagnostics.familyOf("1.1.1.1"));
        assertEquals("IPv6", MtuDiagnostics.familyOf("2606:4700:4700::1111"));
        assertEquals("IPv6", MtuDiagnostics.familyOf("[2606:4700:4700::1111]"));
        assertNotNull(MtuDiagnostics.summarize(MtuDiagnostics.unknown("VPN", "x", "reason")));
    }
}
