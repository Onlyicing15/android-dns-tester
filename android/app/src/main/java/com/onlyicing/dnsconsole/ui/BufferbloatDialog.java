package com.onlyicing.dnsconsole.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.onlyicing.dnsconsole.R;
import com.onlyicing.dnsconsole.engine.BufferbloatAnalyzer;
import com.onlyicing.dnsconsole.engine.BufferbloatConfig;
import com.onlyicing.dnsconsole.engine.BufferbloatTest;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Loaded-latency (bufferbloat) test: idle, download, upload and both at once, with a live
 * timeline and a verdict built only from measured probes.
 *
 * <p>The dialog warns about the traffic before anything is sent (the START button carries the
 * byte estimate), keeps the duration and budget adjustable, and cancels the run — closing its
 * sockets — when the dialog is dismissed.</p>
 */
public final class BufferbloatDialog extends Dialog {

    public interface Listener {
        default void onCopy(String label, String text) {
        }

        default void onFinished(BufferbloatAnalyzer.Result result) {
        }
    }

    private static final int[] DURATIONS = {4000, 6000, 10000};
    private static final long[] DOWN_BUDGETS = {10L * 1000 * 1000, 25L * 1000 * 1000,
            50L * 1000 * 1000};

    private final UiSettings settings;
    private final UiSettings.Palette palette;
    private final Listener listener;
    private final BufferbloatConfig base;
    private final Context ctx;

    private LinearLayout content;
    private ScrollView scroller;
    private TextView status;
    private TextView phaseLine;
    private TextView startButton;
    private TextView cancelButton;
    private TextView copyButton;
    private LinearLayout resultBox;
    private LoadTimelineView timeline;
    private final List<TextView> durationChips = new ArrayList<>();
    private final List<TextView> budgetChips = new ArrayList<>();
    private final List<LoadTimelineView.Point> points = new ArrayList<>();

    private int durationMs = 6000;
    private long downBudget = 25L * 1000 * 1000;
    private BufferbloatTest test;
    private BufferbloatAnalyzer.Result result;
    private int currentPhase = 0;

    public BufferbloatDialog(Context context, UiSettings settings, BufferbloatConfig base,
                             Listener listener) {
        super(context);
        this.settings = settings;
        this.palette = settings.palette();
        this.listener = listener == null ? new Listener() {
        } : listener;
        this.base = base;
        this.ctx = context;
        setTitle("Loaded latency");
    }

    @Override
    protected void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        scroller = new ScrollView(getContext());
        scroller.setId(R.id.settings_root);
        content = Widgets.column(getContext());
        content.setPadding(Widgets.dp(ctx, 12), Widgets.dp(ctx, 10),
                Widgets.dp(ctx, 12), Widgets.dp(ctx, 14));
        content.setBackgroundColor(palette.bg);
        scroller.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroller);
        build();
        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(palette.bg));
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (ctx.getResources().getDisplayMetrics().widthPixels * 0.96f);
            params.height = (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.92f);
            window.setAttributes(params);
            Anim.windowEnter(window, settings.animationDuration());
        }
    }

    private void build() {
        content.removeAllViews();
        content.addView(header());
        content.addView(warning());
        content.addView(section("Duration per load phase"));
        content.addView(chipRow(DURATIONS, true));
        content.addView(section("Traffic budget"));
        content.addView(chipRow(DOWN_BUDGETS, false));

        LinearLayout actions = Widgets.row(getContext());
        actions.setPadding(0, Widgets.dp(ctx, 8), 0, 0);
        startButton = Widgets.action(getContext(), "START", palette.onAccent);
        startButton.setBackgroundResource(R.drawable.bg_button_primary);
        startButton.setOnClickListener(v -> start());
        cancelButton = Widgets.action(getContext(), "CANCEL", palette.text);
        cancelButton.setOnClickListener(v -> stopRun());
        copyButton = Widgets.action(getContext(), "COPY REPORT", palette.text);
        copyButton.setOnClickListener(v -> copyReport());
        actions.addView(startButton, weighted(1.2f));
        actions.addView(cancelButton, weighted(1f));
        actions.addView(copyButton, weighted(1.2f));
        content.addView(actions);

        status = Widgets.text(getContext(), "Idle until you start.", 10f, palette.textDim);
        status.setPadding(0, Widgets.dp(ctx, 6), 0, Widgets.dp(ctx, 2));
        content.addView(status);

        phaseLine = Widgets.text(getContext(), "", 9.5f, palette.textFaint);
        content.addView(phaseLine);

        timeline = new LoadTimelineView(getContext());
        timeline.setColors(palette.accent, palette.warn, palette.err, palette.textFaint);
        LinearLayout.LayoutParams timelineParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Widgets.dp(ctx, 54));
        timelineParams.topMargin = Widgets.dp(ctx, 6);
        content.addView(timeline, timelineParams);

        content.addView(section("Result"));
        resultBox = Widgets.column(getContext());
        content.addView(resultBox);
        if (result != null) renderResult(result);
        updateLabels();
        ThemeApplier.applyAppearance(content, settings);
    }

    private View header() {
        LinearLayout column = Widgets.column(getContext());
        TextView title = Widgets.text(getContext(), "LOADED LATENCY", 11f, palette.text);
        title.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        title.setLetterSpacing(0.12f);
        column.addView(title);
        column.addView(Widgets.text(getContext(), "Is your connection queueing under load?",
                9.5f, palette.textDim));
        column.addView(Widgets.text(getContext(), "Path: " + (base.sockets == null
                || base.sockets.label().isEmpty() ? "default network" : base.sockets.label()),
                8.5f, palette.textFaint));
        return column;
    }

    private View warning() {
        LinearLayout box = Widgets.column(getContext());
        box.setPadding(Widgets.dp(ctx, 8), Widgets.dp(ctx, 6), Widgets.dp(ctx, 8),
                Widgets.dp(ctx, 6));
        box.setBackgroundResource(R.drawable.bg_panel);
        TextView text = Widgets.text(getContext(), "This test sends real traffic to your"
                + " network: " + base.withBudgets(downBudget, downBudget / 3).trafficEstimate()
                + ". Nothing is uploaded until you press START, and the run stops at the"
                + " budget or when you cancel.", 9f, palette.warn);
        text.setLineSpacing(0, 1.15f);
        box.addView(text);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = Widgets.dp(ctx, 6);
        box.setLayoutParams(params);
        return box;
    }

    private View section(String title) {
        TextView header = Widgets.text(getContext(), title.toUpperCase(Locale.ROOT), 8.5f,
                palette.textFaint);
        header.setLetterSpacing(0.1f);
        header.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        header.setPadding(0, Widgets.dp(ctx, 8), 0, Widgets.dp(ctx, 2));
        return header;
    }

    private View chipRow(int[] values, boolean durations) {
        LinearLayout row = Widgets.row(getContext());
        List<TextView> chips = durations ? durationChips : budgetChips;
        chips.clear();
        for (int value : values) {
            String label = durations ? (value / 1000) + "s" : (value / 1_000_000) + " MB";
            boolean on = durations ? durationMs == value : downBudget == value;
            TextView chip = Widgets.chip(getContext(), label, on, palette.accent, palette.textDim);
            chip.setOnClickListener(v -> {
                if (durations) durationMs = value;
                else downBudget = value;
                refreshChips();
                updateLabels();
            });
            chips.add(chip);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Widgets.dp(ctx, 5);
            row.addView(chip, params);
        }
        return row;
    }

    private View chipRow(long[] values, boolean budgets) {
        LinearLayout row = Widgets.row(getContext());
        budgetChips.clear();
        for (long value : values) {
            String label = (value / 1_000_000) + " MB";
            TextView chip = Widgets.chip(getContext(), label, downBudget == value,
                    palette.accent, palette.textDim);
            chip.setOnClickListener(v -> {
                downBudget = value;
                refreshChips();
                updateLabels();
            });
            budgetChips.add(chip);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Widgets.dp(ctx, 5);
            row.addView(chip, params);
        }
        return row;
    }

    private void refreshChips() {
        for (TextView chip : durationChips) {
            boolean on = chip.getText().toString().equals((durationMs / 1000) + "s");
            chip.setBackgroundResource(on ? R.drawable.bg_chip_on : R.drawable.bg_chip_off);
            chip.setTextColor(on ? palette.accent : palette.textDim);
        }
        for (TextView chip : budgetChips) {
            boolean on = chip.getText().toString().equals((downBudget / 1_000_000) + " MB");
            chip.setBackgroundResource(on ? R.drawable.bg_chip_on : R.drawable.bg_chip_off);
            chip.setTextColor(on ? palette.accent : palette.textDim);
        }
    }

    private void updateLabels() {
        BufferbloatConfig config = config();
        startButton.setText(config.combinedPhase ? "START" : "START");
        cancelButton.setEnabled(test != null && test.running());
        copyButton.setEnabled(result != null);
        phaseLine.setText("Budget: " + config.trafficEstimate()
                + " · estimated " + (config.estimatedDurationMs() / 1000) + "s");
    }

    private BufferbloatConfig config() {
        return base.withDuration(Math.max(2000, durationMs), durationMs, 1200)
                .withBudgets(downBudget, Math.max(2_000_000, downBudget / 3));
    }

    private void start() {
        if (test != null && test.running()) return;
        points.clear();
        timeline.clear();
        resultBox.removeAllViews();
        result = null;
        BufferbloatConfig config = config();
        status.setTextColor(palette.textDim);
        status.setText("Starting · " + config.trafficEstimate());
        startButton.setEnabled(false);
        test = new BufferbloatTest();
        test.start(config, new BufferbloatTest.Listener() {
            @Override
            public void onPhase(final String phase) {
                runOnUiThread(() -> {
                    currentPhase = phaseIndex(phase);
                    phaseLine.setText("Phase: " + phase.toUpperCase(Locale.ROOT));
                });
            }

            @Override
            public void onSample(final String phase, final double rtt, final boolean ok) {
                runOnUiThread(() -> {
                    LoadTimelineView.Point point = new LoadTimelineView.Point(rtt, ok,
                            phaseIndex(phase));
                    points.add(point);
                    timeline.addPoint(point);
                    status.setText(ok ? fmt(rtt) + " ms · " + phase
                            : "no answer · " + phase);
                });
            }

            @Override
            public void onLog(String level, String message) {
                // Surfaced in the result box; the dialog does not own the app log.
            }

            @Override
            public void onFinished(final BufferbloatAnalyzer.Result finished) {
                runOnUiThread(() -> {
                    result = finished;
                    startButton.setEnabled(true);
                    cancelButton.setEnabled(false);
                    status.setTextColor(finished.hasMeasurement() ? palette.text : palette.warn);
                    status.setText(finished.cancelled ? "Cancelled — partial samples kept"
                            : finished.summaryLine());
                    renderResult(finished);
                    updateLabels();
                    listener.onFinished(finished);
                });
            }
        });
    }

    private void stopRun() {
        if (test != null) {
            status.setText("Cancelling…");
            test.cancel();
        }
    }

    private void copyReport() {
        if (result == null) return;
        listener.onCopy("Pinglens loaded latency",
                BufferbloatAnalyzer.report(result, config()));
    }

    /** Renders a result; public so the layout can be exercised without a live network run. */
    public void showResult(BufferbloatAnalyzer.Result shown) {
        this.result = shown;
        if (resultBox != null) {
            renderResult(shown);
            updateLabels();
        }
    }

    /** The timeline, for tests. */
    public LoadTimelineView timelineView() {
        return timeline;
    }

    private void renderResult(BufferbloatAnalyzer.Result shown) {
        resultBox.removeAllViews();
        if (shown == null) return;
        if (!shown.hasMeasurement()) {
            resultBox.addView(Widgets.text(getContext(), shown.error.isEmpty()
                    ? "No measurement" : "Not measured — " + shown.error, 10f, palette.warn));
            return;
        }
        for (BufferbloatAnalyzer.Phase phase : shown.phases()) {
            if (phase == null) continue;
            LinearLayout row = Widgets.row(getContext());
            row.setPadding(0, Widgets.dp(ctx, 1), 0, Widgets.dp(ctx, 1));
            row.addView(cell(phase.name, 0.24f, palette.text, true));
            row.addView(cell(phase.medianText(), 0.2f, palette.text, false));
            row.addView(cell(phase.measured() ? "p95 " + fmt(phase.p95) : "p95 —", 0.2f,
                    palette.textDim, false));
            row.addView(cell(phase.measured() ? "±" + fmt(phase.jitter) : "±—", 0.18f,
                    palette.textDim, false));
            row.addView(cell(fmt(phase.lossPct) + "% loss", 0.18f,
                    phase.lossPct > 1 ? palette.warn : palette.textDim, false));
            resultBox.addView(row);
        }
        LinearLayout grades = Widgets.row(getContext());
        grades.setPadding(0, Widgets.dp(ctx, 6), 0, 0);
        grades.addView(cell("added", 0.22f, palette.textFaint, true));
        grades.addView(cell(shown.measured(shown.download)
              ? "+" + fmt(shown.increase(shown.download)) + " ms down" : "— down", 0.28f,
                gradeColor(shown.grade(shown.download)), true));
        grades.addView(cell(shown.measured(shown.upload)
              ? "+" + fmt(shown.increase(shown.upload)) + " ms up" : "— up", 0.28f,
                gradeColor(shown.grade(shown.upload)), true));
        grades.addView(cell(!shown.measured(shown.combined) ? "" : "+"
                + fmt(shown.increase(shown.combined)) + " both", 0.22f, palette.textDim, false));
        resultBox.addView(grades);
        resultBox.addView(Widgets.text(getContext(), "Grades " + shown.grade() + " · "
                + shown.primaryText(), 10f, palette.text));
        resultBox.addView(Widgets.text(getContext(), "Confidence: " + shown.confidenceText()
                + " · " + (shown.durationMs / 1000) + "s · "
                + ((shown.downloadBytes + shown.uploadBytes) / 1024 / 1024) + " MB used",
                8.5f, palette.textFaint));
        for (String line : BufferbloatAnalyzer.recommendations(shown)) {
            TextView text = Widgets.text(getContext(), "• " + line, 9f, palette.textDim);
            text.setPadding(0, Widgets.dp(ctx, 2), 0, 0);
            resultBox.addView(text);
        }
        ThemeApplier.applyAppearance(resultBox, settings);
    }

    private int gradeColor(String grade) {
        if ("A".equals(grade) || "B".equals(grade)) return palette.ok;
        if ("C".equals(grade)) return palette.warn;
        return palette.err;
    }

    private TextView cell(String text, float weight, int color, boolean bold) {
        TextView view = Widgets.text(getContext(), text, 9f, color);
        if (bold) view.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight));
        return view;
    }

    private LinearLayout.LayoutParams weighted(float weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        params.rightMargin = Widgets.dp(ctx, 5);
        return params;
    }

    private static int phaseIndex(String name) {
        if ("idle".equals(name)) return 0;
        if ("download".equals(name)) return 1;
        if ("upload".equals(name)) return 2;
        return 3;
    }

    /** Dialog has no runOnUiThread; results arrive from the engine thread. */
    private void runOnUiThread(Runnable action) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            action.run();
        } else {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(action);
        }
    }

    @Override
    public void dismiss() {
        // Closing the dialog must not leave a load generator running on the network.
        if (test != null) test.cancel();
        super.dismiss();
    }

    private static String fmt(double value) {
        return value < 0 ? "—" : String.format(Locale.US, "%.1f", value);
    }
}
