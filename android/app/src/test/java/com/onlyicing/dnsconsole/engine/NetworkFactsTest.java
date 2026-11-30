package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class NetworkFactsTest {

    private static NetworkFacts.PathInfo wifi(boolean active, int mtu) {
        return new NetworkFacts.PathInfo(null, "wifi · wlan0", "wifi", "wlan0", false, true,
                true, active, false, mtu, "LinkProperties");
    }

    private static NetworkFacts.PathInfo cellular() {
        return new NetworkFacts.PathInfo(null, "cellular · rmnet0", "cellular", "rmnet0", false,
                true, true, false, true, 1500, "LinkProperties");
    }

    private static NetworkFacts.PathInfo vpn(int mtu) {
        return new NetworkFacts.PathInfo(null, "vpn · tun0", "vpn", "tun0", true, true,
                true, true, false, mtu, "LinkProperties");
    }

    @Test
    public void prefersValidatedWifiAsTheDirectCandidate() {
        NetworkFacts facts = NetworkFacts.of(Arrays.asList(vpn(1280), cellular(), wifi(true, 1500)));
        assertEquals("wlan0", facts.direct().iface);
        assertEquals("tun0", facts.vpn().iface);
        assertTrue(facts.hasVpn());
        assertTrue(facts.summary().contains("VPN"));
    }

    @Test
    public void withoutAVpnOnlyDirectIsAvailable() {
        NetworkFacts facts = NetworkFacts.of(Arrays.asList(wifi(true, 1500)));
        assertNull(facts.vpn());
        assertNotNull(facts.direct());
        assertFalse(facts.hasVpn());
    }

    @Test
    public void aVpnOnlyDeviceHasNoDirectCandidate() {
        NetworkFacts facts = NetworkFacts.of(Arrays.asList(vpn(1280)));
        assertNotNull(facts.vpn());
        assertNull(facts.direct());
        assertTrue(facts.summary().contains("VPN only"));
    }

    @Test
    public void unavailableFactsReportTheirReason() {
        NetworkFacts facts = NetworkFacts.unavailable("ACCESS_NETWORK_STATE denied");
        assertFalse(facts.available);
        assertTrue(facts.summary().contains("ACCESS_NETWORK_STATE denied"));
        assertNull(facts.vpn());
        assertNull(facts.direct());
    }

    @Test
    public void mtuTextNeverInventsAValue() {
        NetworkFacts.PathInfo unknown = new NetworkFacts.PathInfo(null, "wifi", "wifi", "wlan0",
                false, true, true, false, false, 0, "");
        assertEquals("MTU unknown", unknown.mtuText());
        assertEquals("1500 MTU", wifi(true, 1500).mtuText());
    }
}
