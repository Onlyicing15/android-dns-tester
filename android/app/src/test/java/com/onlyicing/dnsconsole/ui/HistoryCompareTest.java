package com.onlyicing.dnsconsole.ui;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class HistoryCompareTest {

    private static HistoryStore.Entry entry(long at, String target, String transport,
                                           HistoryStore.Row... rows) {
        return new HistoryStore.Entry(at, 1000, false, transport, 8, "Test target", target, 0,
                Arrays.asList(rows));
    }

    @Test
    public void comparisonReportsDeltasAndSurvivors() {
        HistoryStore.Row before = new HistoryStore.Row("Cloudflare", "1.1.1.1", 20, 2, 0, 1);
        HistoryStore.Row after = new HistoryStore.Row("Cloudflare", "1.1.1.1", 12, 1.5, 0, 1);
        HistoryStore.Row gone = new HistoryStore.Row("Old", "203.0.113.9", 40, 4, 0, 2);
        HistoryStore.Entry previous = entry(1000, "t", "UDP", before, gone);
        HistoryStore.Entry current = entry(2000, "t", "UDP", after);

        String report = HistoryStore.compare(current, previous);
        assertTrue(report.contains("Cloudflare"));
        assertTrue(report.contains("-8.0"));
        assertTrue(report.contains("removed"));
        assertTrue(report.contains("previous:"));
        assertTrue(report.contains("current:"));
    }

    @Test
    public void differentConditionsAreFlagged() {
        HistoryStore.Row row = new HistoryStore.Row("A", "1.1.1.1", 10, 1, 0, 1);
        HistoryStore.Entry previous = entry(1000, "t1", "UDP", row);
        HistoryStore.Entry current = entry(2000, "t2", "TCP", row);
        String report = HistoryStore.compare(current, previous);
        assertTrue(report.contains("different targets"));
        assertTrue(report.contains("different transports"));
    }

    @Test
    public void partialCsvUsesSixtyPercentNaming() {
        String csv = HistoryStore.partialCsv(new java.util.ArrayList<>(), "t");
        assertTrue(csv.startsWith("target,resolver,address,country"));
    }
}
