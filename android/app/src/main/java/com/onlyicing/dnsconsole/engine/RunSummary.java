package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Everything one run produced, plus the aggregation the UI needs. */
public final class RunSummary {

    public final List<UnitResult> units;
    public final List<EdgeResult> edges;
    public final boolean cancelled;
    public final long startedAt;
    public final long durationMs;
    public final BenchmarkConfig config;
    public final List<Resolver> resolvers;
    public final List<TargetService> targets;
    /** Network path the run was actually executed on ("AUTO", "VPN · tun0 · 1280 MTU", ...). */
    public final String pathLabel;
    /** Extra context recorded with the run (interfaces, transports, MTU, reachability notes). */
    public final String networkSummary;

    public RunSummary(List<UnitResult> units, List<EdgeResult> edges, boolean cancelled,
                      long startedAt, long durationMs, BenchmarkConfig config,
                      List<Resolver> resolvers, List<TargetService> targets) {
        this(units, edges, cancelled, startedAt, durationMs, config, resolvers, targets,
                config == null ? "AUTO" : config.path, "");
    }

    public RunSummary(List<UnitResult> units, List<EdgeResult> edges, boolean cancelled,
                      long startedAt, long durationMs, BenchmarkConfig config,
                      List<Resolver> resolvers, List<TargetService> targets,
                      String pathLabel, String networkSummary) {
        this.units = Collections.unmodifiableList(new ArrayList<>(units));
        this.edges = Collections.unmodifiableList(new ArrayList<>(edges));
        this.cancelled = cancelled;
        this.startedAt = startedAt;
        this.durationMs = durationMs;
        this.config = config;
        this.resolvers = Collections.unmodifiableList(new ArrayList<>(resolvers));
        this.targets = Collections.unmodifiableList(new ArrayList<>(targets));
        this.pathLabel = pathLabel == null ? "AUTO" : pathLabel;
        this.networkSummary = networkSummary == null ? "" : networkSummary;
    }

    public boolean isEmpty() {
        return units.isEmpty();
    }

    /** Ranked rows for one target, one row per resolver. */
    public List<ResultRow> rowsFor(String targetKey) {
        return rowsFor(units, targetKey);
    }

    /** Same aggregation over a partial unit list (used for live results during a run). */
    public static List<ResultRow> rowsFor(List<UnitResult> units, String targetKey) {
        Map<String, List<UnitResult>> grouped = new LinkedHashMap<>();
        for (UnitResult unit : units) {
            if (!unit.target.key.equals(targetKey)) continue;
            String key = unit.resolver.key();
            List<UnitResult> list = grouped.get(key);
            if (list == null) {
                list = new ArrayList<>();
                grouped.put(key, list);
            }
            list.add(unit);
        }
        List<ResultRow> rows = new ArrayList<>();
        for (List<UnitResult> list : grouped.values()) {
            rows.add(ResultRow.aggregate(list));
        }
        return Ranking.rank(rows);
    }

    public List<ResultRow> allRows() {
        List<ResultRow> all = new ArrayList<>();
        for (TargetService target : targets) {
            all.addAll(rowsFor(target.key));
        }
        return all;
    }

    public EdgeResult edgeFor(String targetKey) {
        for (EdgeResult edge : edges) {
            if (edge.targetKey.equals(targetKey)) return edge;
        }
        return null;
    }

    public TargetService target(String targetKey) {
        for (TargetService target : targets) {
            if (target.key.equals(targetKey)) return target;
        }
        return null;
    }

    public int timeouts() {
        int total = 0;
        for (UnitResult unit : units) total += unit.timeouts;
        return total;
    }

    public int connectionFailures() {
        int total = 0;
        for (UnitResult unit : units) total += unit.connectionFailures;
        return total;
    }

    public int invalidReplies() {
        int total = 0;
        for (UnitResult unit : units) total += unit.invalidReplies;
        return total;
    }

    public int successes() {
        int total = 0;
        for (UnitResult unit : units) total += unit.samples.size();
        return total;
    }
}
