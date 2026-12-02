package com.onlyicing.dnsconsole.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.onlyicing.dnsconsole.engine.Ranking;
import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.ResultRow;
import com.onlyicing.dnsconsole.engine.TargetService;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The compact table row must show real metrics, and never invent a zero for a missing one. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ResultLineTest {

    private static final TargetService TARGET = new TargetService("t", "Test", "web",
            Arrays.asList("one.example"), 443);

    private static ResultRow row(Resolver resolver, List<Double> samples, int failures,
                                 int verifiedHosts) {
        return new ResultRow(resolver, TARGET, samples, failures, 1, verifiedHosts,
                verifiedHosts > 0 ? "203.0.113.9" : null, Arrays.asList("one.example"));
    }

    private static Resolver resolver() {
        return new Resolver("Cloudflare", "1.1.1.1", "Cloudflare", false);
    }

    @Test
    public void everyRequestedMetricIsOnTheRow() {
        ResultRow data = row(resolver(),
                new ArrayList<>(Arrays.asList(10.0, 12.0, 14.0, 80.0)), 0, 1);
        data.tcpMs = 8.4;
        Ranking.rank(Collections.singletonList(data));

        String text = ResultLine.metrics(data, UiSettings.GRAPHITE).toString();
        assertTrue(text, text.contains("DNS 13.0ms"));
        assertTrue(text, text.contains("P95 80.0ms"));
        assertTrue(text, text.contains("JIT "));
        assertTrue(text, text.contains("LOSS 0%"));
        assertTrue(text, text.contains("TCP 8.4ms"));
        assertTrue(text, text.contains("n 4"));
        assertEquals("a healthy ranked row has no status token", "", ResultLine.status(data));
        assertTrue(text.startsWith("DNS "));
        assertTrue(ResultLine.score(data).startsWith("S "));
    }

    @Test
    public void unavailableMetricsAreDashesNotZeros() {
        ResultRow data = row(resolver(), Collections.<Double>emptyList(), 0, 1);
        String text = ResultLine.metrics(data, UiSettings.GRAPHITE).toString();

        assertTrue(text, text.contains("DNS —"));
        assertTrue(text, text.contains("P95 —"));
        assertTrue(text, text.contains("JIT —"));
        assertTrue(text, text.contains("LOSS —"));
        assertTrue(text, text.contains("TCP —"));
        assertTrue(text, text.contains("n 0"));
        assertFalse("no fabricated latency", text.contains("0.0ms"));
        assertEquals("an unranked row has no score", "—", ResultLine.score(data));
    }

    @Test
    public void jitterNeedsTwoSamplesAndTcpNeedsAMeasurement() {
        ResultRow data = row(resolver(), new ArrayList<>(Collections.singletonList(12.0)), 0, 1);
        String text = ResultLine.metrics(data, UiSettings.GRAPHITE).toString();
        assertTrue(text, text.contains("DNS 12.0ms"));
        assertTrue("one sample has no jitter", text.contains("JIT —"));
        assertTrue("TCP was not measured", text.contains("TCP —"));
    }

    @Test
    public void countryIsExplicitWhenUnknown() {
        assertEquals("unknown", ResultLine.country(resolver()));
        Resolver detected = resolver();
        detected.applyCountry("de", "Germany", "high");
        assertEquals("DE · high", ResultLine.country(detected));
        detected.applyCountry("fr", "France", "low");
        assertEquals("FR · low", ResultLine.country(detected));
    }

    @Test
    public void statusSeparatesVerificationFromEligibility() {
        ResultRow unverified = row(resolver(), new ArrayList<>(Arrays.asList(1.0, 2.0, 3.0)), 0, 0);
        assertEquals("NO ANSWER", ResultLine.status(unverified));
        assertTrue(ResultLine.metrics(unverified, UiSettings.GRAPHITE).toString()
                .startsWith("NO ANSWER · "));

        ResultRow tooFewSamples = row(resolver(), new ArrayList<>(Arrays.asList(1.0, 2.0)), 0, 1);
        assertEquals("UNRANKED", ResultLine.status(tooFewSamples));
    }

    @Test
    public void lossSeverityUsesThePalette() {
        ResultRow clean = row(resolver(), new ArrayList<>(Arrays.asList(1.0, 2.0, 3.0)), 0, 1);
        Ranking.rank(Collections.singletonList(clean));
        String healthy = ResultLine.metrics(clean, UiSettings.GRAPHITE).toString();
        assertTrue(healthy, healthy.contains("LOSS 0%"));

        ResultRow lossy = row(resolver(), new ArrayList<>(Arrays.asList(1.0, 2.0)), 2, 1);
        assertTrue(ResultLine.metrics(lossy, UiSettings.GRAPHITE).toString().contains("LOSS 50%"));
    }
}
