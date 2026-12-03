package com.onlyicing.dnsconsole.ui;

import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import java.util.Locale;

/**
 * The independent country monitor: shows what a run would do before any request is made,
 * then live processed/known/failed/skipped/remaining counts, with Stop and Refresh.
 *
 * <p>It owns no thread and no timer. Starting, stopping and refreshing are callbacks to the
 * activity, which owns the single bounded batch in {@link CountryService}.</p>
 */
public final class CountryMonitorDialog {

    public interface Listener {
        /** Start one batch; {@code forceRefresh} re-queries even fresh records. */
        void onStart(boolean forceRefresh);

        /** Stop the batch; completed verdicts stay saved. */
        void onCancelRun();
    }

    private final AlertDialog dialog;
    private final TextView planView;
    private final TextView progressView;
    private final TextView stateView;
    private final Listener listener;
    private boolean runActive;

    public CountryMonitorDialog(Context context, UiSettings settings, String planSummary,
                                boolean canStart, String blockedReason, Listener listener) {
        this.listener = listener;
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(context.getResources().getDisplayMetrics().density * 12);
        body.setPadding(pad, pad, pad, 0);

        planView = new TextView(context);
        planView.setText(planSummary == null ? "" : planSummary);
        planView.setTextSize(11f);
        body.addView(planView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progressView = new TextView(context);
        progressView.setTextSize(10f);
        progressView.setTypeface(Typeface.MONOSPACE);
        progressView.setText("Not started.");
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.topMargin = Math.round(pad * 0.6f);
        body.addView(progressView, progressParams);

        stateView = new TextView(context);
        stateView.setTextSize(9.5f);
        stateView.setText(canStart ? "Stored countries are reused; only missing, stale or "
                + "expired records are queried." : blockedReason);
        LinearLayout.LayoutParams stateParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stateParams.topMargin = Math.round(pad * 0.6f);
        body.addView(stateView, stateParams);

        this.startable = canStart;
        dialog = new AlertDialog.Builder(context)
                .setTitle("Monitor countries")
                .setView(body)
                .setPositiveButton("MONITOR", null)
                .setNeutralButton("REFRESH", null)
                .setNegativeButton("CLOSE", null)
                .create();
        // Buttons are wired here so the dialog stays open across start/stop/refresh.
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                        new android.view.View.OnClickListener() {
                            @Override
                            public void onClick(android.view.View v) {
                                if (startable && !runActive && listener != null) {
                                    listener.onStart(false);
                                }
                            }
                        });
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(
                        new android.view.View.OnClickListener() {
                            @Override
                            public void onClick(android.view.View v) {
                                if (listener == null) return;
                                if (runActive) listener.onCancelRun();
                                else listener.onStart(true);
                            }
                        });
                setRunActive(false, startable);
            }
        });
    }

    private boolean startable;

    public void show() {
        dialog.show();
    }

    public boolean isShowing() {
        return dialog.isShowing();
    }

    public android.view.Window getWindow() {
        return dialog.getWindow();
    }

    public void dismiss() {
        if (dialog.isShowing()) dialog.dismiss();
    }

    /** Live counts while the batch runs. */
    public void setProgress(int processed, int total, int known, int unknown, int failed,
                            int skipped, int remaining) {
        progressView.setText(String.format(Locale.US,
                "%d/%d processed · %d known · %d failed · %d skipped · %d remaining",
                processed, total, known, failed, skipped, remaining));
        setRunActive(true, true);
    }

    /** Final counts, including a cancelled batch. */
    public void setFinished(int known, int unknown, int failed, int skipped, boolean cancelled) {
        progressView.setText(String.format(Locale.US,
                "%s · %d known · %d unknown · %d failed · %d skipped",
                cancelled ? "Stopped" : "Finished", known, unknown, failed, skipped));
        setRunActive(false, true);
    }

    public void setPlan(String summary) {
        planView.setText(summary == null ? "" : summary);
    }

    /** Enables/disables the batch buttons and flips Refresh into Stop while running. */
    public void setRunActive(boolean active, boolean enabled) {
        this.runActive = active;
        if (!dialog.isShowing()) return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(startable && enabled && !active);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setText(active ? "STOP" : "REFRESH");
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(enabled);
    }

    public void setState(String message) {
        stateView.setText(message == null ? "" : message);
    }
}
