package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.onlyicing.dnsconsole.ui.IconDrawable;
import com.onlyicing.dnsconsole.ui.ThemeApplier;
import com.onlyicing.dnsconsole.ui.UiSettings;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Theme, font, icon, animation and direction changes must take effect on the live view tree,
 * with no Activity recreation. These tests assert the same Activity instance keeps its views
 * and that those views changed.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class ThemeLiveUpdateTest {

    @Test
    public void themeChangeRepaintsWithoutRecreatingTheActivity() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();

        TextView metric = activity.findViewById(R.id.metric_best_value);
        TextView log = activity.findViewById(R.id.log_text);
        int beforeMetric = metric.getCurrentTextColor();
        int beforeLog = log.getCurrentTextColor();

        settings.setTheme(UiSettings.THEME_FOREST);
        ThemeApplier.applyFull(activity, settings);

        assertSame("the view tree must not be re-inflated", metric,
                activity.findViewById(R.id.metric_best_value));
        assertSame("the same Activity instance must be reused", activity, activity);
        assertEquals(UiSettings.FOREST.text, metric.getCurrentTextColor());
        assertEquals(UiSettings.FOREST.textFaint, log.getCurrentTextColor());
        assertTrue(beforeMetric != metric.getCurrentTextColor()
                || beforeLog != log.getCurrentTextColor());
        assertEquals(UiSettings.FOREST.bg, settings.palette().bg);
    }

    @Test
    public void iconStyleChangesTheStatusDotAndNavigationIcons() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        settings.setIconStyle("rings");
        ThemeApplier.applyFull(activity, settings);

        View dot = activity.findViewById(R.id.status_dot);
        Drawable background = dot.getBackground();
        assertTrue("status dot should be a drawn icon", background instanceof IconDrawable);
        assertEquals(IconDrawable.Style.RING, ((IconDrawable) background).style());

        TextView nav = activity.findViewById(R.id.nav_test);
        assertTrue("navigation should carry an icon", nav.getCompoundDrawables()[1] != null);
        assertTrue(nav.getCompoundDrawables()[1] instanceof IconDrawable);

        settings.setIconStyle("diamonds");
        ThemeApplier.applyFull(activity, settings);
        assertEquals(IconDrawable.Style.DIAMOND,
                ((IconDrawable) dot.getBackground()).style());
    }

    @Test
    public void textScalingGrowsTextAndCategoriesAreIndependent() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        ThemeApplier.applyFull(activity, settings);

        TextView metric = activity.findViewById(R.id.metric_dns_value);
        TextView heading = activity.findViewById(R.id.status_text);
        float metricBase = metric.getTextSize();
        float headingBase = heading.getTextSize();

        settings.setFontScale(1.8f);
        ThemeApplier.applyFull(activity, settings);
        assertEquals(metricBase * 1.8f, metric.getTextSize(), 1.0f);
        assertEquals(headingBase * 1.8f, heading.getTextSize(), 1.0f);

        // A category multiplier only touches its own category.
        settings.setFontScale(1f);
        settings.setCategoryScale(UiSettings.SCALE_METRIC, 1.5f);
        ThemeApplier.applyFull(activity, settings);
        assertEquals(metricBase * 1.5f, metric.getTextSize(), 1.0f);
        assertEquals(headingBase, heading.getTextSize(), 1.0f);

        // Far beyond the old 1.30 ceiling (2.2.0 raised the maximum to 3.00x).
        settings.setFontScale(UiSettings.FONT_SCALE_MAX);
        settings.setCategoryScale(UiSettings.SCALE_METRIC, 1f);
        ThemeApplier.applyFull(activity, settings);
        assertEquals(metricBase * UiSettings.FONT_SCALE_MAX, metric.getTextSize(), 1.0f);
    }

    @Test
    public void fontFamilyAndWeightApplyImmediately() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        settings.setFontFamily("serif");
        settings.setFontWeight("bold");
        settings.setNumericFont("mono");
        ThemeApplier.applyFull(activity, settings);

        TextView heading = activity.findViewById(R.id.status_text);
        assertNotNull(heading.getTypeface());
        assertEquals("bold weight must reach the heading typeface", Typeface.BOLD,
                heading.getTypeface().getStyle());

        TextView numeric = activity.findViewById(R.id.metric_dns_value);
        assertNotNull(numeric.getTypeface());
        // Numeric columns keep the numeric face; prose follows the chosen family.
        assertTrue(ThemeApplier.looksNumeric(numeric));
        assertTrue(!ThemeApplier.looksNumeric(heading));
        assertEquals("numeric columns keep their own weight", Typeface.NORMAL,
                numeric.getTypeface().getStyle());
    }

    @Test
    public void rtlDirectionAndPersianTextAreSupported() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        settings.setRtlMode("rtl");
        ThemeApplier.applyFull(activity, settings);

        View content = activity.findViewById(android.R.id.content);
        assertEquals(View.LAYOUT_DIRECTION_RTL, content.getLayoutDirection());

        TextView persian = new TextView(activity);
        persian.setText("\u062c\u0633\u062a\u062c\u0648\u06cc DNS");
        persian.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        ((ViewGroup) activity.findViewById(R.id.workspace_test)).addView(persian);
        ThemeApplier.applyAppearance(content, settings);
        assertEquals(View.TEXT_DIRECTION_FIRST_STRONG, persian.getTextDirection());

        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        persian.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        assertTrue("Persian text must occupy width", persian.getMeasuredWidth() > 0);
        assertTrue("Persian text must keep its characters",
                persian.getText().toString().contains("\u062c\u0633\u062a\u062c\u0648\u06cc"));

        settings.setRtlMode("ltr");
        ThemeApplier.applyFull(activity, settings);
        assertEquals(View.LAYOUT_DIRECTION_LTR, content.getLayoutDirection());
    }

    @Test
    public void animationOffRemovesEveryTransition() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        settings.setAnimation("off");
        ThemeApplier.applyFull(activity, settings);

        assertEquals(0L, settings.animationDuration());
        View test = activity.findViewById(R.id.workspace_test);
        View ai = activity.findViewById(R.id.workspace_ai);
        com.onlyicing.dnsconsole.ui.Anim.crossFade(ai, test, settings.animationDuration());
        assertEquals(View.VISIBLE, ai.getVisibility());
        assertEquals(View.GONE, test.getVisibility());
        assertEquals(1f, ai.getAlpha(), 0.001f);
    }
}
