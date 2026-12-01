package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class RankingProfilesTest {

    private final TargetService target =
            new TargetService("t", "Test", "web", Arrays.asList("host.example"), 443);

    private ResultRow row(String name, String address, double[] samples, int failures,
                          double tcpMs) {
        List<Double> values = new ArrayList<>();
        for (double value : samples) values.add(value);
        ResultRow row = new ResultRow(new Resolver(name, address, "test", false), target,
                values, failures, 1, 1, "203.0.113.9", target.hosts);
        row.tcpMs = tcpMs;
        return row;
    }

    private static double[] samples(double... values) {
        return values;
    }

    @Test
    public void fastestIsTheLegacyOrdering() {
        List<ResultRow> rows = new ArrayList<>();
        rows.add(row("Slow", "1.0.0.1", samples(40, 42, 41), 0, 0));
        rows.add(row("Fast", "1.0.0.2", samples(8, 9, 8), 0, 0));
        List<ResultRow> ranked = Ranking.rank(rows, RankProfile.FASTEST);
        assertEquals("Fast", ranked.get(0).resolver.name);
        assertEquals(1, ranked.get(0).rank);
        assertEquals("Fastest", ranked.get(0).scoringProfile);
    }

    @Test
    public void gamingPrefersAStableTailOverASpikyMedian() {
        List<ResultRow> rows = new ArrayList<>();
        // 10 ms median but a 150 ms tail; the other is 12 ms with no tail.
        rows.add(row("Spiky", "1.0.0.1", samples(10, 10, 10, 10, 150), 0, 0));
        rows.add(row("Steady", "1.0.0.2", samples(12, 12, 12, 12, 12), 0, 0));
        List<ResultRow> ranked = Ranking.rank(rows, RankProfile.GAMING);
        assertEquals("Steady", ranked.get(0).resolver.name);
    }

    @Test
    public void mostReliablePrefersNoFailuresOverSpeed() {
        List<ResultRow> rows = new ArrayList<>();
        // 9/10 answered (still eligible at 90%) and faster than the perfect row.
        rows.add(row("Risky", "1.0.0.1", samples(5, 5, 5), 1, 0));
        rows.add(row("Solid", "1.0.0.2", samples(14, 14, 14, 14, 14, 14, 14, 14, 14, 14), 0, 0));
        List<ResultRow> ranked = Ranking.rank(rows, RankProfile.MOST_RELIABLE);
        assertTrue(ranked.get(0).eligible);
        assertEquals("Solid", ranked.get(0).resolver.name);
    }

    @Test
    public void lowestP95IgnoresMedianWhenTheTailIsWorse() {
        List<ResultRow> rows = new ArrayList<>();
        rows.add(row("TailSpike", "1.0.0.1", samples(5, 5, 200), 0, 0));
        rows.add(row("Flat", "1.0.0.2", samples(20, 20, 20), 0, 0));
        List<ResultRow> ranked = Ranking.rank(rows, RankProfile.LOWEST_P95);
        assertEquals("Flat", ranked.get(0).resolver.name);
    }

    @Test
    public void lowestJitterUsesConsecutiveDifferences() {
        List<ResultRow> rows = new ArrayList<>();
        rows.add(row("Wobbly", "1.0.0.1", samples(10, 40, 10, 40), 0, 0));
        rows.add(row("Even", "1.0.0.2", samples(22, 22, 22, 22), 0, 0));
        List<ResultRow> ranked = Ranking.rank(rows, RankProfile.LOWEST_JITTER);
        assertEquals("Even", ranked.get(0).resolver.name);
    }

    @Test
    public void bestTcpUsesTheHandshakeNotTheDnsMedian() {
        List<ResultRow> rows = new ArrayList<>();
        rows.add(row("FastDnsSlowTcp", "1.0.0.1", samples(5, 5, 5), 0, 60));
        rows.add(row("SlowDnsFastTcp", "1.0.0.2", samples(15, 15, 15), 0, 8));
        List<ResultRow> ranked = Ranking.rank(rows, RankProfile.BEST_TCP);
        assertEquals("SlowDnsFastTcp", ranked.get(0).resolver.name);
        assertTrue(Ranking.explain(ranked.get(0), RankProfile.BEST_TCP, null)
                .contains("TCP handshake"));
    }

    @Test
    public void bestTcpWithoutMeasurementsSaysSoInsteadOfInventing() {
        List<ResultRow> rows = new ArrayList<>();
        rows.add(row("A", "1.0.0.1", samples(5, 5, 5), 0, 0));
        rows.add(row("B", "1.0.0.2", samples(9, 9, 9), 0, 0));
        List<ResultRow> ranked = Ranking.rank(rows, RankProfile.BEST_TCP);
        assertEquals("A", ranked.get(0).resolver.name);
        String explanation = Ranking.explain(ranked.get(0), RankProfile.BEST_TCP, null);
        assertTrue(explanation, explanation.contains("TCP handshake: not measured"));
    }

    @Test
    public void customWeightsChangeTheWinner() {
        // Fast median but a terrible tail versus a flat, slightly slower resolver.
        List<ResultRow> rows = new ArrayList<>();
        rows.add(row("Fast", "1.0.0.1", samples(5, 5, 60), 0, 0));
        rows.add(row("Flat", "1.0.0.2", samples(15, 15, 15), 0, 0));
        RankWeights medianOnly = RankWeights.of(1, 0, 0, 0, 0, 0, 0, 0);
        RankWeights p95Only = RankWeights.of(0, 0, 1, 0, 0, 0, 0, 0);
        assertEquals("Fast", Ranking.rank(rows, RankProfile.CUSTOM, medianOnly).get(0)
                .resolver.name);
        List<ResultRow> again = new ArrayList<>();
        again.add(row("Fast", "1.0.0.1", samples(5, 5, 60), 0, 0));
        again.add(row("Flat", "1.0.0.2", samples(15, 15, 15), 0, 0));
        assertEquals("Flat", Ranking.rank(again, RankProfile.CUSTOM, p95Only).get(0)
                .resolver.name);
    }

    @Test
    public void countryRankingGroupsResolversByCountry() {
        List<ResultRow> rows = new ArrayList<>();
        Resolver de1 = new Resolver("DE fast", "1.0.0.1", "test", false);
        de1.applyCountry("DE", "Germany", "high");
        Resolver de2 = new Resolver("DE slow", "1.0.0.2", "test", false);
        de2.applyCountry("DE", "Germany", "high");
        Resolver fr = new Resolver("FR mid", "1.0.0.3", "test", false);
        fr.applyCountry("FR", "France", "medium");
        rows.add(withResolver(de1, samples(5, 5, 5)));
        rows.add(withResolver(fr, samples(10, 10, 10)));
        rows.add(withResolver(de2, samples(20, 20, 20)));
        List<ResultRow> ranked = Ranking.rank(rows, RankProfile.COUNTRY);
        assertEquals("DE fast", ranked.get(0).resolver.name);
        assertEquals("DE slow", ranked.get(1).resolver.name);
        assertEquals(2, ranked.get(1).countryRank);
        assertEquals("DE", Ranking.groupOf(ranked.get(0)));
        assertEquals("FR", Ranking.groupOf(ranked.get(2)));
    }

    @Test
    public void explanationListsWeightsTieBreakAndConfidence() {
        ResultRow row = row("Only", "1.0.0.1", samples(10, 11, 10), 0, 12);
        Ranking.rank(new ArrayList<>(Arrays.asList(row)), RankProfile.BALANCED);
        String text = Ranking.explain(row, RankProfile.BALANCED, null);
        assertTrue(text.contains("BALANCED"));
        assertTrue(text.contains("Weights:"));
        assertTrue(text.contains("Tie-break:"));
        assertTrue(text.contains("confidence"));
        assertTrue(text.contains("score"));
    }

    @Test
    public void confidenceGrowsWithSamplesAndVerification() {
        ResultRow thin = row("Thin", "1.0.0.1", samples(10, 10, 10), 0, 0);
        ResultRow thick = row("Thick", "1.0.0.2",
                samples(10, 10, 10, 10, 10, 10, 10, 10, 10, 10), 0, 0);
        assertTrue(Ranking.confidence(thick) > Ranking.confidence(thin));
        assertTrue(Ranking.confidencePercent(thick) >= 90);
    }

    @Test
    public void ineligibleRowsKeepZeroRankAndAreExplained() {
        ResultRow lossy = row("Lossy", "1.0.0.1", samples(5, 5), 4, 0);
        List<ResultRow> ranked = Ranking.rank(new ArrayList<>(Arrays.asList(lossy)),
                RankProfile.FASTEST);
        assertEquals(0, ranked.get(0).rank);
        assertFalse(ranked.get(0).eligible);
        assertTrue(Ranking.explain(lossy, RankProfile.FASTEST, null).contains("Not ranked"));
    }

    @Test
    public void conditionsAreRecordedWithTheRanking() {
        List<ResultRow> rows = new ArrayList<>();
        rows.add(row("A", "1.0.0.1", samples(5, 5, 5), 0, 0));
        Ranking.rank(rows, RankProfile.FASTEST, RankProfile.defaultWeights(RankProfile.FASTEST),
                "UDP · AUTO · 2000 ms timeout");
        assertTrue(rows.get(0).conditions.contains("UDP"));
        assertTrue(Ranking.explain(rows.get(0), RankProfile.FASTEST, null)
                .contains("Conditions: UDP"));
    }

    private ResultRow withResolver(Resolver resolver, double[] samples) {
        List<Double> values = new ArrayList<>();
        for (double value : samples) values.add(value);
        return new ResultRow(resolver, target, values, 0, 1, 1, "203.0.113.9", target.hosts);
    }
}
