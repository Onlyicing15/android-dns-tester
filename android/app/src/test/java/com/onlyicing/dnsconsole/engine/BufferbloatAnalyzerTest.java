package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** The verdict must follow the measurements, and a missing phase must stay unknown. */
public class BufferbloatAnalyzerTest {

    private static double[] flat(double value, int count) {
        double[] out = new double[count];
        for (int i = 0; i < count; i++) out[i] = value;
        return out;
    }

    private static BufferbloatAnalyzer.Result result(double idle, double down, double up,
                                                     double both) {
        BufferbloatAnalyzer.Phase i = BufferbloatAnalyzer.phase("idle", flat(idle, 24), 0, 0);
        BufferbloatAnalyzer.Phase d = BufferbloatAnalyzer.phase("download", flat(down, 24), 0,
                30_000_000);
        BufferbloatAnalyzer.Phase u = BufferbloatAnalyzer.phase("upload", flat(up, 24), 0,
                8_000_000);
        BufferbloatAnalyzer.Phase c = BufferbloatAnalyzer.phase("combined", flat(both, 24), 0,
                40_000_000);
        return new BufferbloatAnalyzer.Result(i, d, u, c, 21_000, 30_000_000, 8_000_000, false,
                "AUTO · Wi-Fi", "", System.currentTimeMillis());
    }

    @Test
    public void phaseStatisticsMatchTheSamples() {
        double[] values = {10, 20, 30, 40, 50, 60, 70, 80, 90, 100};
        BufferbloatAnalyzer.Phase phase = BufferbloatAnalyzer.phase("x", values, 2, 0);
        assertEquals(55, phase.median, 0.001);
        assertEquals(95.5, phase.p95, 0.001);
        assertEquals(10, phase.min, 0.001);
        assertEquals(100, phase.max, 0.001);
        // mean absolute consecutive difference is constant 10 for a linear ramp
        assertEquals(10, phase.jitter, 0.001);
        // 2 failures out of 12 probes
        assertEquals(100.0 * 2 / 12, phase.lossPct, 0.001);
        assertTrue(phase.measured());
    }

    @Test
    public void gradingFollowsAddedLatency() {
        assertEquals("A", result(20, 25, 30, 40).grade(result(20, 25, 30, 40).download));
        BufferbloatAnalyzer.Result mild = result(20, 70, 60, 80);
        assertEquals("B", mild.grade(mild.download));
        assertEquals("B", mild.grade(mild.upload));
        BufferbloatAnalyzer.Result bad = result(20, 220, 130, 300);
        assertEquals("F", bad.grade(bad.download));
        assertEquals("D", bad.grade(bad.upload));
        assertEquals(BufferbloatAnalyzer.Primary.DOWNLOAD, bad.primary());
    }

    @Test
    public void uploadShapedCongestionIsNamed() {
        BufferbloatAnalyzer.Result uploadHeavy = result(20, 40, 260, 280);
        assertEquals(BufferbloatAnalyzer.Primary.UPLOAD, uploadHeavy.primary());
        assertTrue(uploadHeavy.primaryText().contains("upload-side"));
        List<String> advice = BufferbloatAnalyzer.recommendations(uploadHeavy);
        boolean mentionsShaping = false;
        for (String line : advice) {
            if (line.toLowerCase().contains("upload") && line.toLowerCase().contains("qos")) {
                mentionsShaping = true;
            }
            assertFalse("the app must not claim it can change router settings",
                    line.toLowerCase().contains("we will change") || line.contains("applied"));
        }
        assertTrue("upload congestion must get egress shaping advice", mentionsShaping);
        assertTrue("the recommendation must state the app cannot change router settings",
                advice.get(advice.size() - 1).toLowerCase().contains("cannot change"));
    }

    @Test
    public void balancedCongestionIsReportedAsBoth() {
        BufferbloatAnalyzer.Result both = result(20, 180, 185, 320);
        assertEquals(BufferbloatAnalyzer.Primary.BOTH, both.primary());
        assertTrue(both.primaryText().contains("both directions"));
        // +160 ms is a D by the published bands (100-200 ms), +300 ms is an F.
        assertEquals("D", both.grade(both.download));
        assertEquals("F", both.grade(both.combined));
    }

    @Test
    public void cleanConnectionIsReportedAsNoProblem() {
        BufferbloatAnalyzer.Result clean = result(18, 21, 20, 26);
        assertEquals(BufferbloatAnalyzer.Primary.NONE, clean.primary());
        assertEquals("A", clean.grade(clean.download));
        assertTrue(BufferbloatAnalyzer.recommendations(clean).get(0).contains("within"));
    }

    @Test
    public void missingPhasesStayUnknownInsteadOfGuessing() {
        BufferbloatAnalyzer.Result unknown = BufferbloatAnalyzer.unknown("VPN · unavailable",
                "no VPN network is active");
        assertFalse(unknown.hasMeasurement());
        assertEquals(BufferbloatAnalyzer.Primary.UNKNOWN, unknown.primary());
        assertTrue(unknown.summaryLine().contains("no VPN network is active"));
        assertEquals("?", unknown.grade(unknown.download));
        assertEquals("?", unknown.grade(unknown.upload));
        assertTrue(BufferbloatAnalyzer.recommendations(unknown).isEmpty());
        assertTrue(BufferbloatAnalyzer.report(unknown, null).contains("no VPN network is active"));
    }

    @Test
    public void reportCarriesMethodBudgetsAndLimits() {
        BufferbloatAnalyzer.Result measured = result(20, 120, 40, 180);
        BufferbloatConfig config = BufferbloatConfig.defaults("example.com", 443, null);
        String report = BufferbloatAnalyzer.report(measured, config);
        assertNotNull(report);
        assertTrue(report.contains("download: median"));
        assertTrue(report.contains("Added latency"));
        assertTrue(report.contains("Primary finding: download-side congestion"));
        assertTrue(report.contains("Method: a TCP handshake"));
        assertTrue(report.contains("Limits:"));
        assertTrue("budget must be described", report.contains("MB"));
    }

    @Test
    public void confidenceScalesWithProbeCount() {
        BufferbloatAnalyzer.Result many = result(20, 40, 40, 40);
        assertTrue(many.confidenceText().startsWith("high"));
        BufferbloatAnalyzer.Phase idle = BufferbloatAnalyzer.phase("idle", flat(20, 4), 0, 0);
        BufferbloatAnalyzer.Phase down = BufferbloatAnalyzer.phase("download", flat(40, 4), 0, 0);
        BufferbloatAnalyzer.Result few = new BufferbloatAnalyzer.Result(idle, down, null, null,
                4000, 0, 0, false, "", "", 0);
        assertTrue(few.confidenceText().startsWith("low"));
    }
}
