package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class NetworkAdvisorTest {

    private static final TargetService TARGET =
            new TargetService("t", "Test", "web", Arrays.asList("host.example"), 443);

    private static NetworkFacts facts() {
        NetworkFacts.PathInfo vpn = new NetworkFacts.PathInfo(null, "vpn · tun0", "vpn", "tun0",
                true, true, true, true, false, 1280, "LinkProperties");
        NetworkFacts.PathInfo wifi = new NetworkFacts.PathInfo(null, "wifi · wlan0", "wifi", "wlan0",
                false, true, true, false, false, 1500, "LinkProperties");
        return NetworkFacts.of(Arrays.asList(vpn, wifi));
    }

    private static RunSummary summary(String path, double median, int timeouts, int connFailures) {
        Resolver resolver = new Resolver("Alpha", "192.0.2.1", "test", false);
        UnitResult unit = new UnitResult(resolver, TARGET, "host.example",
                Arrays.asList(median, median, median), 0, Collections.<String>emptyList(),
                true, "203.0.113.1", null, timeouts, connFailures, 0);
        return new RunSummary(Arrays.asList(unit), new ArrayList<EdgeResult>(), false, 0L, 100,
                new BenchmarkConfig(false, 8, 2000, 4, false), Arrays.asList(resolver),
                Arrays.asList(TARGET), path, "");
    }

    @Test
    public void blockedDirectPathIsReportedAsAWarning() {
        List<NetworkAdvisor.Finding> findings = NetworkAdvisor.analyze(facts(),
                ComparisonReport.build(summary("VPN", 40, 0, 0), summary("DIRECT", 10, 0, 0), "t"),
                null, null, "", "EPERM: operation not permitted");
        assertTrue(findings.stream().anyMatch(f -> f.title.equals("Direct path blocked")
                && f.severity.equals("WARN")));
        assertTrue(findings.stream().anyMatch(f -> f.title.startsWith("VPN adds latency")));
    }

    @Test
    public void missingVpnIsOnlyInformational() {
        NetworkFacts wifiOnly = NetworkFacts.of(Collections.singletonList(
                new NetworkFacts.PathInfo(null, "wifi · wlan0", "wifi", "wlan0", false, true,
                        true, true, false, 1500, "LinkProperties")));
        List<NetworkAdvisor.Finding> findings = NetworkAdvisor.analyze(wifiOnly, null, null, null,
                "", "");
        assertTrue(findings.stream().anyMatch(f -> f.title.equals("No VPN network is active")
                && f.severity.equals("INFO")));
        assertTrue(findings.stream().anyMatch(f -> f.title.equals("No VPN/Direct comparison yet")));
    }

    @Test
    public void unavailableNetworkStateIsReportedOnce() {
        List<NetworkAdvisor.Finding> findings = NetworkAdvisor.analyze(
                NetworkFacts.unavailable("ACCESS_NETWORK_STATE denied"), null, null, null, "", "");
        assertTrue(findings.size() >= 1);
        assertTrue(findings.get(0).detail.contains("ACCESS_NETWORK_STATE denied"));
    }

    @Test
    public void tunnelOverheadComesFromMeasuredMtus() {
        MtuDiagnostics.Result vpn = MtuDiagnostics.measure("VPN", "1.1.1.1", "IPv4", 1280,
                "LinkProperties", new MtuDiagnostics.SizeProbe() {
                    @Override
                    public DnsProber.SizeProbe probe(int bytes) {
                        return new DnsProber.SizeProbe(bytes, true, "reply received");
                    }
                }, new int[]{1472, 1280});
        MtuDiagnostics.Result direct = MtuDiagnostics.measure("DIRECT", "1.1.1.1", "IPv4", 1500,
                "LinkProperties", new MtuDiagnostics.SizeProbe() {
                    @Override
                    public DnsProber.SizeProbe probe(int bytes) {
                        return new DnsProber.SizeProbe(bytes, true, "reply received");
                    }
                }, new int[]{1472, 1280});
        List<NetworkAdvisor.Finding> findings = NetworkAdvisor.analyze(facts(), null, vpn, direct,
                "", "");
        assertTrue(findings.stream().anyMatch(f -> f.title.equals("Tunnel overhead")));
    }

    @Test
    public void runWarningsUseThatRunsCountersOnly() {
        List<String> warnings = NetworkAdvisor.warnings(summary("VPN", 40, 3, 2));
        assertFalse(warnings.isEmpty());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("connection level")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("timed out")));
        assertTrue(NetworkAdvisor.warnings(summary("VPN", 40, 0, 0)).isEmpty());
    }
}
