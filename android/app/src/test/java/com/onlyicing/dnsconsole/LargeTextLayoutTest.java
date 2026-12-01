package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.onlyicing.dnsconsole.ui.ThemeApplier;
import com.onlyicing.dnsconsole.ui.UiSettings;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * At the largest text sizes the top bar and the setup panel must not clip their labels:
 * containers are wrap_content with a minimum height and text views grow with the scale.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class LargeTextLayoutTest {

    private static void layout(MainActivity activity) {
        View content = activity.findViewById(android.R.id.content);
        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        content.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY));
        content.layout(0, 0, metrics.widthPixels, metrics.heightPixels);
    }

    private static void assertNoClipping(View view, String path) {
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            CharSequence content = text.getText();
            if (content != null && content.length() > 0 && text.getVisibility() == View.VISIBLE
                    && text.getMeasuredHeight() > 0) {
                assertTrue(path + " clipped: measured " + text.getMeasuredHeight()
                                + " < line height " + text.getLineHeight()
                                + " for \"" + content + "\"",
                        text.getMeasuredHeight() + 1 >= text.getLineHeight());
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                assertNoClipping(group.getChildAt(i), path + "/" + i);
            }
        }
    }

    @Test
    public void largestTextScaleDoesNotClipTheTopBarOrSetupPanel() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        settings.setFontScale(UiSettings.FONT_SCALE_MAX);
        settings.setCategoryScale(UiSettings.SCALE_METRIC, 1.3f);
        settings.setCategoryScale(UiSettings.SCALE_HEADING, 1.2f);
        ThemeApplier.applyFull(activity, settings);
        layout(activity);

        assertNoClipping(activity.findViewById(R.id.workspace_test), "workspace");
        assertTrue(activity.findViewById(R.id.btn_network).getVisibility() == View.VISIBLE);
        assertTrue(activity.findViewById(R.id.path_compare).getMeasuredWidth() > 0);
    }

    @Test
    public void numericColumnsGrowWithTheChosenScaleInsteadOfStayingFixed() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        ThemeApplier.applyFull(activity, settings);
        layout(activity);
        TextView samples = activity.findViewById(R.id.samples_value);
        int smallWidth = samples.getMeasuredWidth();

        settings.setFontScale(2f);
        ThemeApplier.applyFull(activity, settings);
        layout(activity);
        assertTrue("numeric field should widen: " + smallWidth + " -> " + samples.getMeasuredWidth(),
                samples.getMeasuredWidth() >= smallWidth);
        assertEquals(2.0f, samples.getTextSize() / (activity.getResources()
                .getDisplayMetrics().scaledDensity * 10f), 0.15f);
    }

    @Test
    public void twoAndAHalfAndThreeTimesDoNotBreakTheWorkspace() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        for (float scale : new float[]{2.0f, 2.5f, 3.0f}) {
            settings.setFontScale(scale);
            settings.setCategoryScale(UiSettings.SCALE_METRIC, 1.4f);
            ThemeApplier.applyFull(activity, settings);
            layout(activity);
            assertTrue("scale " + scale + ": the workspace must keep a usable height",
                    activity.findViewById(R.id.workspace_test).getMeasuredHeight() > 0);
            assertTrue("scale " + scale + ": the resolver list must not collapse",
                    activity.findViewById(R.id.resolver_list).getMeasuredHeight() > 0);
            assertTrue("scale " + scale + ": the config readouts must stay visible",
                    activity.findViewById(R.id.samples_value).getMeasuredHeight() > 0);
            assertTrue("scale " + scale + ": the run button must stay visible",
                    activity.findViewById(R.id.btn_run).getMeasuredWidth() > 0);
            assertNoClipping(activity.findViewById(R.id.panel_topbar_root),
                    "topbar@" + scale);
            assertNoClipping(activity.findViewById(R.id.metric_dns_value), "metrics@" + scale);
        }
        assertEquals(3.0f, settings.fontScale(), 0.001f);
    }

    @Test
    @Config(qualifiers = "w900dp-h400dp-land-xxhdpi")
    public void landscapeAtLargeTextKeepsPanelsMeasured() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        settings.setFontScale(2.0f);
        ThemeApplier.applyFull(activity, settings);
        layout(activity);
        assertTrue(activity.findViewById(R.id.workspace_test).getMeasuredHeight() > 0);
        assertTrue(activity.findViewById(R.id.resolver_list).getMeasuredHeight() > 0);
        assertTrue(activity.findViewById(R.id.target_list).getMeasuredHeight() > 0);
        assertNoClipping(activity.findViewById(R.id.panel_topbar_root), "wide-topbar");
    }

    @Test
    public void rtlLayoutKeepsEverythingMeasured() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        settings.setRtlMode("rtl");
        settings.setFontScale(1.6f);
        ThemeApplier.applyFull(activity, settings);
        layout(activity);

        assertEquals(View.LAYOUT_DIRECTION_RTL,
                activity.findViewById(android.R.id.content).getLayoutDirection());
        assertTrue("the workspace must keep a usable height",
                activity.findViewById(R.id.workspace_test).getMeasuredHeight() > 0);
        assertTrue("the resolver list must not collapse",
                activity.findViewById(R.id.resolver_list).getMeasuredHeight() > 0);
        assertNoClipping(activity.findViewById(R.id.panel_topbar_root), "topbar");
    }
}
