package com.onlyicing.dnsconsole.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Typeface;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class UiSettingsTest {

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        new UiSettings(context).reset();
    }

    @Test
    public void everySettingPersistsAcrossInstances() {
        UiSettings settings = new UiSettings(context);
        settings.setTheme(UiSettings.THEME_VIOLET);
        settings.setFontScale(1.6f);
        settings.setCategoryScale(UiSettings.SCALE_METRIC, 1.3f);
        settings.setFontFamily("serif");
        settings.setFontWeight("bold");
        settings.setNumericFont("sans");
        settings.setIconStyle("diamonds");
        settings.setAnimation("off");
        settings.setRtlMode("rtl");
        settings.setDensity("compact");
        settings.setNetworkPath("COMPARE");

        UiSettings reloaded = new UiSettings(context);
        assertEquals(UiSettings.THEME_VIOLET, reloaded.theme());
        assertEquals(1.6f, reloaded.fontScale(), 0.001f);
        assertEquals(1.3f, reloaded.categoryScale(UiSettings.SCALE_METRIC), 0.001f);
        assertEquals("serif", reloaded.fontFamily());
        assertEquals("bold", reloaded.fontWeight());
        assertEquals("sans", reloaded.numericFont());
        assertEquals("diamonds", reloaded.iconStyle());
        assertEquals("off", reloaded.animation());
        assertEquals("rtl", reloaded.rtlMode());
        assertEquals("compact", reloaded.density());
        assertEquals("COMPARE", reloaded.networkPath());
        assertTrue(reloaded.isRtl());
    }

    @Test
    public void valuesAreClampedToUsableRanges() {
        UiSettings settings = new UiSettings(context);
        settings.setFontScale(9f);
        assertEquals(UiSettings.FONT_SCALE_MAX, settings.fontScale(), 0.001f);
        settings.setFontScale(0.1f);
        assertEquals(UiSettings.FONT_SCALE_MIN, settings.fontScale(), 0.001f);
        settings.setCategoryScale(UiSettings.SCALE_LOG, 50f);
        assertEquals(UiSettings.CATEGORY_SCALE_MAX, settings.categoryScale(UiSettings.SCALE_LOG), 0.001f);
        settings.setCategoryScale(UiSettings.SCALE_LOG, 0f);
        assertEquals(UiSettings.CATEGORY_SCALE_MIN, settings.categoryScale(UiSettings.SCALE_LOG), 0.001f);

        // Even the largest legal combination is bounded.
        settings.setFontScale(UiSettings.FONT_SCALE_MAX);
        settings.setCategoryScale(UiSettings.SCALE_BODY, UiSettings.CATEGORY_SCALE_MAX);
        assertEquals(UiSettings.EFFECTIVE_SCALE_MAX, settings.effectiveScale(UiSettings.SCALE_BODY), 0.001f);
    }

    @Test
    public void themesMapToTheirPaletteAndCustomColorsStayReadable() {
        UiSettings settings = new UiSettings(context);
        settings.setTheme(UiSettings.THEME_FOREST);
        assertSame(UiSettings.FOREST, settings.palette());

        settings.setCustomColors(0xFFFFFFFF, 0xFFF2F2F2, 0xFF003366);
        settings.setTheme(UiSettings.THEME_CUSTOM);
        UiSettings.Palette custom = settings.palette();
        assertEquals(0xFFFFFFFF, custom.bg);
        // Text on a very light background must be dark, not the default near-white.
        assertTrue(UiSettings.relativeLuminance(custom.text) < 0.5);
        assertTrue(UiSettings.relativeLuminance(custom.onAccent) > 0.5 || custom.onAccent == 0xFFFFFFFF);
    }

    @Test
    public void fontFamiliesAllResolveIncludingAMissingImport() {
        UiSettings settings = new UiSettings(context);
        for (String family : UiSettings.FONT_FAMILIES) {
            Typeface typeface = settings.typeface(family, Typeface.NORMAL);
            assertNotNull("family " + family, typeface);
        }
        settings.setCustomFont("/definitely/not/here.ttf", "missing.ttf");
        assertFalse(settings.hasCustomFont());
        assertNotNull(settings.typeface("custom", Typeface.NORMAL));
        assertEquals("Imported…", UiSettings.fontLabel("custom"));
    }

    @Test
    public void animationOffMeansZeroDuration() {
        UiSettings settings = new UiSettings(context);
        settings.setAnimation("off");
        assertFalse(settings.animationsEnabled());
        assertEquals(0L, settings.animationDuration());
        settings.setAnimation("fast");
        assertTrue(settings.animationsEnabled());
        assertEquals(80L, settings.animationDuration());
        settings.setAnimation("slow");
        assertEquals(300L, settings.animationDuration());
    }

    @Test
    public void iconAndPortraitSettingsHaveConcreteValues() {
        UiSettings settings = new UiSettings(context);
        assertEquals(5, settings.iconStyles().length);
        for (String id : UiSettings.ICON_STYLES) {
            assertNotNull(IconDrawable.styleOf(id));
        }
        assertEquals(IconDrawable.Style.DIAMOND, IconDrawable.styleOf("diamonds"));
        assertEquals(IconDrawable.Style.BAR, IconDrawable.of("bars", 0xFFFFFFFF).style());
        settings.setRtlMode("ltr");
        assertFalse(settings.isRtl());
        assertEquals("AUTO", new UiSettings(context).networkPath());
    }

    @Test
    public void resetRestoresDefaults() {
        UiSettings settings = new UiSettings(context);
        settings.setTheme(UiSettings.THEME_AMBER);
        settings.setFontScale(2f);
        settings.reset();
        assertEquals(UiSettings.THEME_GRAPHITE, settings.theme());
        assertEquals(1f, settings.fontScale(), 0.001f);
        assertEquals("dots", settings.iconStyle());
        assertEquals("AUTO", settings.networkPath());
    }
}
