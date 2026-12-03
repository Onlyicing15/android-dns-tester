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

public class RankingTest {

    private final TargetService target =
            new TargetService("t", "Test service", "web", Arrays.asList("host.example"), 443);

    private static Resolver resolver(String name, String address) {
        return new Resolver(name, address, "test", false);
    }

    private ResultRow row(Resolver resolver, double... samples) {
        return rowDetailed(resolver, 1, 1, 0, samples);
    }

    private ResultRow rowDetailed(Resolver resolver, int verifiedHosts, int hostCount, int failures,
                                  double... samples) {
        List<Double> values = new ArrayList<>();
        for (double value : samples) values.add(value);
        return new ResultRow(resolver, target, values, failures, hostCount, verifiedHosts,
                verifiedHosts > 0 ? "203.0.113.1" : null, target.hosts);
    }

    @Test
    public void lowestMedianWins() {
        List<ResultRow> rows = new ArrayList<>();
        rows.add(row(resolver("Slow", "1.0.0.1"), 40, 42, 41));
        rows.add(row(resolver("Fast", "1.0.0.2"), 8, 9, 8));
        rows.add(row(resolver("Mid", "1.0.0.3"), 20, 21, 20));

        List<ResultRow> ranked = Ranking.rank(rows);

        assertEquals("Fast", ranked.get(0).resolver.name);
        assertEquals(1, ranked.get(0).rank);
        assertEquals(2, ranked.get(1).rank);
        assertEquals(3, ranked.get(2).rank);
        assertEquals("Fast", Ranking.best(ranked).resolver.name);
    }

    @Test
    public void resolverThatCannotResolveTheTargetIsNeverRanked() {
        List<ResultRow> rows = new ArrayList<>();
        rows.add(rowDetailed(resolver("Fast but broken", "1.0.0.1"), 0, 1, 0, 1, 1, 1));
        rows.add(row(resolver("Honest", "1.0.0.2"), 20, 20, 20));

        List<ResultRow> ranked = Ranking.rank(rows);

        assertFalse(ranked.get(0).resolver.name.equals("Fast but broken"));
        assertEquals(0, rows.get(0).rank);
        assertEquals(1, rows.get(1).rank);
        assertEquals("Honest", Ranking.best(ranked).resolver.name);
    }

    @Test
    public void highFailureRateIsIneligible() {
        ResultRow lossy = rowDetailed(resolver("Lossy", "1.0.0.1"), 1, 1, 2, 5, 5);
        assertEquals(0.5, lossy.successRate, 0.0001);
        assertFalse(Ranking.isEligible(lossy));
        assertEquals(0, Ranking.rank(new ArrayList<>(Collections.singletonList(lossy))).get(0).rank);
    }

    @Test
    public void tooFewSamplesIsIneligible() {
        assertFalse(Ranking.isEligible(row(resolver("Thin", "1.0.0.1"), 10, 12)));
        assertTrue(Ranking.isEligible(row(resolver("Enough", "1.0.0.2"), 10, 12, 11)));
    }

    @Test
    public void jitterBreaksATieOnMedian() {
        List<ResultRow> rows = new ArrayList<>();
        rows.add(row(resolver("Steady", "1.0.0.1"), 10, 10, 10));
        rows.add(row(resolver("Spiky", "1.0.0.2"), 2, 18, 10));

        List<ResultRow> ranked = Ranking.rank(rows);

        assertEquals(10.0, ranked.get(0).median, 0.0001);
        assertEquals(10.0, ranked.get(1).median, 0.0001);
        assertEquals("Steady", ranked.get(0).resolver.name);
    }

    @Test
    public void countryRankingKeepsUnknownLastEvenWhenItIsFastest() {
        Resolver german = resolver("German", "1.0.0.1");
        german.applyCountry("DE", "Germany", "high");
        Resolver unlabelled = resolver("Unlabelled", "1.0.0.2");
        List<ResultRow> rows = new ArrayList<>();
        rows.add(row(unlabelled, 1, 1, 1));
        rows.add(row(german, 50, 51, 50));

        List<ResultRow> ranked = Ranking.rank(rows, RankProfile.COUNTRY);

        assertEquals("DE", CountryDirectory.groupOf(ranked.get(0).resolver));
        assertEquals("unknown", CountryDirectory.groupOf(ranked.get(1).resolver));
        assertEquals(1, ranked.get(0).countryRank);
    }

    @Test
    public void overallRankingPoolsEveryTarget() {
        TargetService second =
                new TargetService("t2", "Second", "web", Arrays.asList("other.example"), 443);
        Resolver a = resolver("A", "1.0.0.1");
        Resolver b = resolver("B", "1.0.0.2");
        List<ResultRow> rows = new ArrayList<>();
        rows.add(new ResultRow(a, target, Arrays.asList(10.0, 10.0, 10.0), 0, 1, 1,
                "203.0.113.1", target.hosts));
        rows.add(new ResultRow(a, second, Arrays.asList(20.0, 20.0, 20.0), 0, 1, 1,
                "203.0.113.1", second.hosts));
        rows.add(new ResultRow(b, target, Arrays.asList(12.0, 12.0, 12.0), 0, 1, 1,
                "203.0.113.2", target.hosts));
        rows.add(new ResultRow(b, second, Arrays.asList(12.0, 12.0, 12.0), 0, 1, 1,
                "203.0.113.2", second.hosts));

        Ranking.Overall best = Ranking.bestOverall(rows);

        assertNotNull(best);
        assertEquals("B", best.resolver.name);
        assertEquals(12.0, best.median, 0.0001);
        assertEquals(6, best.samples);
    }
}
