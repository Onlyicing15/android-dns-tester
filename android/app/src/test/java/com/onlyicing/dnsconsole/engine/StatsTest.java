package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class StatsTest {

    @Test
    public void medianHandlesOddAndEvenCounts() {
        assertEquals(3.0, Stats.median(Arrays.asList(1.0, 3.0, 5.0)), 0.0001);
        assertEquals(4.0, Stats.median(Arrays.asList(1.0, 3.0, 5.0, 7.0)), 0.0001);
        assertEquals(0.0, Stats.median(Collections.<Double>emptyList()), 0.0001);
    }

    @Test
    public void jitterIsConsecutiveDifferenceNotDeviation() {
        // |10-20| + |20-10| = 20 over 2 pairs = 10, even though std dev is ~5.8
        assertEquals(10.0, Stats.jitter(Arrays.asList(10.0, 20.0, 10.0)), 0.0001);
        assertEquals(0.0, Stats.jitter(Arrays.asList(7.0)), 0.0001);
    }

    @Test
    public void p95UsesNearestRank() {
        List<Double> values = Arrays.asList(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0);
        assertEquals(10.0, Stats.p95(values), 0.0001);
        assertEquals(7.0, Stats.p95(Arrays.asList(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0)), 0.0001);
    }

    @Test
    public void spikesNeedBothDoubleMedianAndTheFloor() {
        assertEquals(0, Stats.spikes(Arrays.asList(10.0, 11.0, 12.0)));
        // median 10, threshold max(20, 35) = 35
        assertEquals(1, Stats.spikes(Arrays.asList(10.0, 11.0, 12.0, 40.0)));
        // A sub-millisecond resolver must not report 1 ms wobble as a spike: median 1 -> threshold 26
        assertEquals(0, Stats.spikes(Arrays.asList(1.0, 1.0, 1.2, 2.0)));
    }

    @Test
    public void standardDeviationIsPopulation() {
        assertEquals(0.8165, Stats.stddev(Arrays.asList(1.0, 2.0, 3.0)), 0.001);
    }

    @Test
    public void successRateHandlesZeroAttempts() {
        assertEquals(0.0, Stats.successRate(0, 0), 0.0001);
        assertEquals(0.75, Stats.successRate(3, 4), 0.0001);
    }
}
