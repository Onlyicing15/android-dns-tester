package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class AiPromptTest {

    private final TargetService target =
            new TargetService("t", "Test", "web", Arrays.asList("host.example"), 443);

    private ResultRow row(String name, String country, double... samples) {
        Resolver resolver = new Resolver(name, "192.0.2." + (name.hashCode() & 0xFF), "test", false);
        if (country != null) resolver.applyCountry(country, country, "high");
        List<Double> values = new ArrayList<>();
        for (double value : samples) values.add(value);
        ResultRow row = new ResultRow(resolver, target, values, 0, 1, 1, "203.0.113.9",
                target.hosts);
        row.tcpMs = 12;
        return row;
    }

    @Test
    public void largeTablesAreSummarisedRatherThanPastedWhole() {
        List<ResultRow> rows = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            rows.add(row("R" + i, i % 2 == 0 ? "DE" : "FR", 10 + i, 11 + i, 12 + i));
        }
        rows = Ranking.rank(rows, RankProfile.BALANCED);
        String prompt = AiClient.buildPrompt(rows, "UDP · AUTO", "all rows", 100, "AUTO");
        assertTrue(prompt.contains("omitted to keep the summary bounded"));
        assertTrue(prompt.contains("DE="));
        assertTrue(prompt.contains("FR="));
        assertTrue(prompt.contains("TCP"));
        assertTrue("must not dump all 100 rows", prompt.split("\n").length < 40);
    }

    @Test
    public void missingTcpIsStatedNotInvented() {
        ResultRow row = row("Solo", "DE", 10, 11, 12);
        row.tcpMs = 0;
        String prompt = AiClient.buildPrompt(Arrays.asList(row), "UDP", "top 1", 1, "AUTO");
        assertTrue(prompt.contains("not measured"));
        assertTrue(prompt.contains("TCP handshake"));
    }

    @Test
    public void partialScopeIsLabeled() {
        ResultRow row = row("Solo", null, 10, 11, 12);
        String prompt = AiClient.buildPrompt(Arrays.asList(row), "UDP", "partial · top 1", 5, "VPN");
        assertTrue(prompt.contains("partial"));
        assertTrue(prompt.contains("of 5"));
        assertTrue(prompt.contains("unknown"));
        assertTrue(prompt.contains("Do not invent measurements"));
    }

    @Test
    public void completedRunsStillProduceACompactPrompt() {
        Resolver resolver = new Resolver("A", "192.0.2.5", "test", false);
        UnitResult unit = new UnitResult(resolver, target, "host.example",
                Arrays.asList(10.0, 11.0, 12.0), 0, new ArrayList<String>(), true,
                "203.0.113.9", null);
        RunSummary summary = new RunSummary(Arrays.asList(unit), new ArrayList<EdgeResult>(),
                false, System.currentTimeMillis(), 1200,
                new BenchmarkConfig(false, 3, 1000, 2, false), Arrays.asList(resolver),
                Arrays.asList(target));
        String prompt = AiClient.buildPrompt(summary, "t");
        assertEquals(1, summary.rowsFor("t").size());
        assertTrue(prompt.toLowerCase(java.util.Locale.US).contains("median"));
        assertTrue(prompt.contains("A"));
    }
}
