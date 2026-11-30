package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.onlyicing.dnsconsole.engine.NetworkFacts;
import com.onlyicing.dnsconsole.engine.NetworkPath;
import com.onlyicing.dnsconsole.engine.NetworkScanner;
import com.onlyicing.dnsconsole.engine.PathRoute;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Network selection must degrade honestly: when the platform reports no VPN (or no
 * underlying network) the path is Unavailable with a reason, never a silent fallback that
 * would mislabel VPN results as Direct.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class NetworkBindingTest {

    private Context app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
    }

    @Test
    public void scannerReadsThePlatformWithoutCrashing() {
        NetworkFacts facts = NetworkScanner.scan(app);
        assertNotNull(facts);
        assertTrue("either facts or an explicit reason",
                facts.available || !facts.reason.isEmpty());
        assertNotNull(facts.summary());
    }

    @Test
    public void autoPathIsAlwaysUsableAndHasALabel() {
        NetworkFacts facts = NetworkScanner.scan(app);
        PathRoute route = PathRoute.auto(app, facts);
        assertTrue(route.usable());
        assertEquals(PathRoute.State.AUTO, route.state);
        assertTrue(route.label().startsWith("AUTO"));
        route.release();
    }

    @Test
    public void missingVpnIsReportedAsUnavailableWithAReason() {
        NetworkFacts facts = new NetworkFactsTestFacts().wifiOnly();
        PathRoute route = PathRoute.bind(app, facts, NetworkPath.VPN, "example.com", 443, 400);
        assertFalse("no VPN is present, so the path must not be usable", route.usable());
        assertEquals(PathRoute.State.UNAVAILABLE, route.state);
        assertTrue(route.detail.toLowerCase(java.util.Locale.ROOT).contains("vpn"));
        route.release();
    }

    @Test
    public void missingDirectNetworkIsReportedAsUnavailable() {
        NetworkFacts vpnOnly = new NetworkFactsTestFacts().vpnOnly();
        PathRoute route = PathRoute.bind(app, vpnOnly, NetworkPath.DIRECT, "example.com", 443, 400);
        assertFalse(route.usable());
        assertEquals(PathRoute.State.UNAVAILABLE, route.state);
        assertTrue(route.detail.toLowerCase(java.util.Locale.ROOT).contains("non-vpn"));
        route.release();
    }

    @Test
    public void unavailableRouteCarriesItsReason() {
        PathRoute route = PathRoute.unavailable(NetworkPath.DIRECT, "VPN lockdown");
        assertFalse(route.usable());
        assertEquals("VPN lockdown", route.detail);
        assertTrue(route.label().contains("unavailable"));
    }

    @Test
    public void aFactsHandleWithoutAPlatformNetworkNeverClaimsBinding() {
        // Facts built off-device carry no android.net.Network; binding must say so.
        NetworkFacts facts = new NetworkFactsTestFacts().wifiOnly();
        PathRoute route = PathRoute.bind(app, facts, NetworkPath.DIRECT, null, 443, 300);
        assertEquals(PathRoute.State.BOUND, route.state);
        assertTrue(route.detail.contains("no platform network handle"));
        route.release();
    }

    /** Small helper holding synthetic facts (no Android Network objects). */
    private static final class NetworkFactsTestFacts {
        NetworkFacts wifiOnly() {
            return NetworkFacts.of(java.util.Collections.singletonList(
                    new NetworkFacts.PathInfo(null, "wifi · wlan0", "wifi", "wlan0", false, true,
                            true, true, false, 1500, "LinkProperties")));
        }

        NetworkFacts vpnOnly() {
            return NetworkFacts.of(java.util.Collections.singletonList(
                    new NetworkFacts.PathInfo(null, "vpn · tun0", "vpn", "tun0", true, true,
                            true, true, false, 1280, "LinkProperties")));
        }
    }
}
