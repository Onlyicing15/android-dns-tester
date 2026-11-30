package com.onlyicing.dnsconsole.ui;

import android.view.View;

/**
 * Small animation helpers driven by {@link UiSettings#animationDuration()}. When the user
 * chooses "off" the duration is 0 and every helper applies the end state immediately, so
 * disabling animation is a real state change rather than a cosmetic label.
 */
public final class Anim {

    private Anim() {
    }

    public static void crossFade(final View incoming, final View outgoing, long duration) {
        if (incoming == null) return;
        if (duration <= 0 || outgoing == null) {
            if (outgoing != null) {
                outgoing.setVisibility(View.GONE);
                outgoing.setAlpha(1f);
            }
            incoming.setAlpha(1f);
            incoming.setVisibility(View.VISIBLE);
            return;
        }
        incoming.setAlpha(0f);
        incoming.setVisibility(View.VISIBLE);
        incoming.animate().alpha(1f).setDuration(duration).start();
        outgoing.animate().alpha(0f).setDuration(duration).withEndAction(new Runnable() {
            @Override
            public void run() {
                outgoing.setVisibility(View.GONE);
                outgoing.setAlpha(1f);
            }
        }).start();
    }

    public static void fadeIn(View view, long duration) {
        if (view == null) return;
        view.setVisibility(View.VISIBLE);
        if (duration <= 0) {
            view.setAlpha(1f);
            return;
        }
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(duration).start();
    }

    public static void pop(View view, long duration) {
        if (view == null) return;
        if (duration <= 0) {
            view.setScaleX(1f);
            view.setScaleY(1f);
            view.setAlpha(1f);
            return;
        }
        view.setScaleX(0.94f);
        view.setScaleY(0.94f);
        view.setAlpha(0.6f);
        view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(duration).start();
    }

    /** Applies the window enter animation of a dialog, or none when animations are off. */
    public static void windowEnter(android.view.Window window, long duration) {
        if (window == null) return;
        if (duration <= 0) {
            window.setWindowAnimations(0);
        } else if (duration <= 100) {
            window.setWindowAnimations(android.R.style.Animation_Dialog);
        } else {
            window.setWindowAnimations(android.R.style.Animation_Dialog);
        }
    }
}
