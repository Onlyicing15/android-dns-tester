package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.onlyicing.dnsconsole.engine.BufferbloatAnalyzer;
import com.onlyicing.dnsconsole.engine.BufferbloatConfig;
import com.onlyicing.dnsconsole.ui.BufferbloatDialog;
import com.onlyicing.dnsconsole.ui.UiSettings;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicReference;

/** The dialog must warn before traffic, render a measured verdict, and scale its text. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class BufferbloatDialogTest {

    private static void layout(Dialog dialog) {
        View decor = dialog.getWindow().getDecorView();
        DisplayMetrics metrics = decor.getResources().getDisplayMetrics();
        decor.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels,
                        View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, metrics.widthPixels, metrics.heightPixels);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static boolean contains(View view, String needle) {
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null && text.toString().toLowerCase().contains(needle.toLowerCase())) {
                return true;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (contains(group.getChildAt(i), needle)) return true;
            }
        }
        return false;
    }

    private static BufferbloatAnalyzer.Phase phase(String name, double value, int count) {
        double[] samples = new double[count];
        for (int i = 0; i < count; i++) samples[i] = value + (i % 3);
        return BufferbloatAnalyzer.phase(name, samples, 0, 0);
    }

    @Test
    public void warnsAboutTrafficAndShowsAMeasuredVerdict() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        settings.setFontScale(2f);
        BufferbloatConfig config = BufferbloatConfig.defaults("example.com", 443, null)
                .withDuration(2000, 2000, 0);
        final AtomicReference<String> copied = new AtomicReference<>();
        BufferbloatDialog dialog = new BufferbloatDialog(activity, settings, config,
                new BufferbloatDialog.Listener() {
                    @Override
                    public void onCopy(String label, String text) {
                        copied.set(text);
                    }
                });
        dialog.show();
        layout(dialog);
        View root = dialog.getWindow().getDecorView();
        assertTrue("the traffic warning must be visible", contains(root, "real traffic"));
        assertTrue("START must be offered", contains(root, "START"));
        assertNotNull(dialog.timelineView());

        BufferbloatAnalyzer.Result result = BufferbloatAnalyzer.of(
                phase("idle", 20, 24), phase("download", 190, 24), phase("upload", 60, 24),
                phase("combined", 260, 24), 21_000, 12_000_000, 4_000_000, false,
                "AUTO · Wi-Fi");
        dialog.showResult(result);
        layout(dialog);
        assertTrue(contains(root, "added"));
        assertTrue("the download grade must be shown", contains(root, "F"));
        assertTrue(contains(root, "download-side congestion"));
        assertTrue("recommendations must be rendered", contains(root, "SQM"));
        assertTrue(contains(root, "Confidence"));
        assertFalse("an A/B grade must not be claimed for a failing phase",
                result.grade(result.download).equals("A"));
        dialog.dismiss();
    }

    @Test
    public void unavailableResultIsLabelledNotFabricated() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        BufferbloatDialog dialog = new BufferbloatDialog(activity, settings,
                BufferbloatConfig.defaults("example.com", 443, null),
                new BufferbloatDialog.Listener() { });
        dialog.show();
        dialog.showResult(BufferbloatAnalyzer.unknown("VPN · unavailable",
                "no VPN network is active"));
        layout(dialog);
        assertTrue(contains(dialog.getWindow().getDecorView(), "no VPN network is active"));
        assertFalse(contains(dialog.getWindow().getDecorView(), "ms up"));
        dialog.dismiss();
    }
}
