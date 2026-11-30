package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class ComparisonReportTest {

    private static final TargetService TARGET =
            new TargetService("t", "Test", "web", Arrays.asList("host.example"), 443);

    private static UnitResult unit(Resolver resolver, double value, int failures, int timeouts,
                                   int connectionFailures) {
        return new UnitResult(resolver, TARGET, "host.example",
                failures == 0 ? Arrays.asList(value, value, value, value) : Arrays.asList(value, value),
                failures, Collections.<String>emptyList(), true, "203.0.113.1", null,
                timeouts, connectionFailures, 0);
    }

    private static RunSummary summary(String path, Resolver a, double aValue, Resolver b,
                                      double bValue) {
        return summary(path, a, aValue, b, bValue, 0);
    }

    private static RunSummary summary(String path, Resolver a, double aValue, Resolver b,
                                      double bValue, int connectionFailures) {
        List<Resolver> resolvers = Arrays.asList(a, b);
        List<UnitResult> units = new ArrayList<>();
        units.add(unit(a, aValue, 0, 0, 0));
        units.add(unit(b, bValue, 1, 1, connectionFailures));
        return new RunSummary(units, new ArrayList<EdgeResult>(), false, 0L, 1000L,
                new BenchmarkConfig(false, 8, 2000, 4, false), resolvers,
                Arrays.asList(TARGET), path, "");
    }

    @Test
    public void deltasUseOnlyMeasuredNumbers() {
        Resolver a = new Resolver("Alpha", "192.0.2.1", "test", false);
        Resolver b = new Resolver("Beta", "192.0.2.2", "test", false);
        // The VPN run loses one attempt at the connection level; the direct run does not.
        RunSummary vpn = summary("VPN · tun0", a, 40.0, b, 90.0, 1);
        RunSummary direct = summary("DIRECT · wlan0", a, 10.0, b, 60.0);

        ComparisonReport report = ComparisonReport.build(vpn, direct, "t");
        assertTrue(report.hasBothPaths());
        assertEquals(2, report.deltas.size());

        ComparisonReport.Delta alpha = report.deltas.get(0);
        assertEquals("Alpha", alpha.resolver);
        assertEquals(4.0, alpha.ratio(), 0.001);
        assertEquals(30.0, alpha.extraMs(), 0.001);
        assertEquals("DIRECT", alpha.winner());
        assertEquals("4.00×", alpha.ratioText());
        assertEquals("+30.0 ms", alpha.extraText());

        String headline = report.headline();
        assertTrue(headline, headline.contains("slower"));
        assertTrue(headline, headline.contains("Alpha"));
        assertTrue(report.findings().stream().anyMatch(f -> f.contains("connection level")));
    }

    @Test
    public void aResolverMeasuredOnOnlyOnePathIsNotAveraged() {
        Resolver a = new Resolver("Alpha", "192.0.2.1", "test", false);
        Resolver b = new Resolver("Beta", "192.0.2.2", "test", false);
        RunSummary vpn = summary("VPN", a, 40.0, b, 90.0);
        RunSummary direct = new RunSummary(Arrays.asList(unit(a, 10.0, 0, 0, 0)),
                new ArrayList<EdgeResult>(), false, 0L, 500L,
                new BenchmarkConfig(false, 8, 2000, 4, false), Arrays.asList(a, b),
                Arrays.asList(TARGET), "DIRECT", "");

        ComparisonReport report = ComparisonReport.build(vpn, direct, "t");
        ComparisonReport.Delta beta = null;
        for (ComparisonReport.Delta delta : report.deltas) {
            if (delta.resolver.equals("Beta")) beta = delta;
        }
        assertNotNull(beta);
        assertFalse(beta.bothMeasured());
        assertEquals("not comparable", beta.winner());
        assertEquals("—", beta.ratioText());
        assertTrue(report.findings().stream()
                .anyMatch(f -> f.contains("not comparable rather than averaged")));
    }

    @Test
    public void missingPathsProduceAnHonestPlaceholder() {
        Resolver a = new Resolver("Alpha", "192.0.2.1", "test", false);
        ComparisonReport report = ComparisonReport.build(summary("VPN", a, 40.0, a, 40.0), null, "t");
        assertFalse(report.hasBothPaths());
        assertTrue(report.headline().contains("Run a COMPARE test"));
        assertTrue(report.csv().isEmpty() || report.csv().contains("path,target,resolver"));
    }

    @Test
    public void csvCarriesPathContextAndOutcomeCounts() {
        Resolver a = new Resolver("Alpha", "192.0.2.1", "test", false);
        Resolver b = new Resolver("Beta", "192.0.2.2", "test", false);
        ComparisonReport report = ComparisonReport.build(summary("VPN · tun0", a, 40.0, b, 90.0),
                summary("DIRECT · wlan0", a, 10.0, b, 60.0), "t");
        String csv = report.csv();
        assertTrue(csv.contains("path,target,resolver,address"));
        assertTrue(csv.contains("VPN · tun0"));
        assertTrue(csv.contains("DIRECT · wlan0"));
        assertTrue(csv.contains("VPN_vs_DIRECT"));
        assertTrue(csv.contains("timeouts"));
        assertTrue(csv.lines().count() > 4);
    }
}
