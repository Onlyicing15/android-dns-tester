package com.onlyicing.dnsconsole.ui;

import com.onlyicing.dnsconsole.engine.BenchmarkConfig;
import com.onlyicing.dnsconsole.engine.BenchmarkEngine;
import com.onlyicing.dnsconsole.engine.ConnectProber;
import com.onlyicing.dnsconsole.engine.DnsProber;
import com.onlyicing.dnsconsole.engine.LogBus;
import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.RunSummary;
import com.onlyicing.dnsconsole.engine.TargetService;
import com.onlyicing.dnsconsole.engine.UnitResult;

import java.util.ArrayList;
import java.util.List;

/**
 * Owns the running benchmark and its results independently of the Activity, so rotating
 * the phone does not cancel a test or throw its measurements away.
 */
public final class RunController {

    public interface Ui {
        void onProgress(int completed, int total);

        void onUnit(UnitResult unit);

        void onFinished(RunSummary summary);

        void onLog(String level, String message);
    }

    private final BenchmarkEngine engine = new BenchmarkEngine(new DnsProber(), new ConnectProber());
    private final List<UnitResult> units = new ArrayList<>();
    private RunSummary summary;
    private volatile boolean running;
    private volatile int completed;
    private volatile int total;
    private Ui ui;

    public void attach(Ui ui) {
        this.ui = ui;
    }

    public void detach(Ui ui) {
        if (this.ui == ui) this.ui = null;
    }

    public boolean isRunning() {
        return running;
    }

    public int completed() {
        return completed;
    }

    public int total() {
        return total;
    }

    public RunSummary summary() {
        return summary;
    }

    public List<UnitResult> units() {
        synchronized (units) {
            return new ArrayList<>(units);
        }
    }

    public void start(BenchmarkConfig config, List<Resolver> resolvers, List<TargetService> targets) {
        if (running) return;
        summary = null;
        synchronized (units) {
            units.clear();
        }
        completed = 0;
        total = 0;
        running = true;
        engine.start(config, resolvers, targets, new BenchmarkEngine.Listener() {
            @Override
            public void onLog(String level, String message) {
                LogBus.log(level, message);
                Ui current = ui;
                if (current != null) current.onLog(level, message);
            }

            @Override
            public void onProgress(int done, int all) {
                completed = done;
                total = all;
                Ui current = ui;
                if (current != null) current.onProgress(done, all);
            }

            @Override
            public void onUnit(UnitResult unit) {
                synchronized (units) {
                    units.add(unit);
                }
                Ui current = ui;
                if (current != null) current.onUnit(unit);
            }

            @Override
            public void onFinished(RunSummary result) {
                summary = result;
                running = false;
                Ui current = ui;
                if (current != null) current.onFinished(result);
            }
        });
    }

    public void cancel() {
        if (running) engine.cancel();
    }
}
