package com.onlyicing.dnsconsole.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Persisted appearance and workspace preferences. Every option has a concrete,
 * bounded effect; the app never re-themes resources at runtime (that would break
 * state lists), instead {@link ThemeApplier} repaints the inflated view tree.
 */
public final class UiSettings {

    public static final String THEME_GRAPHITE = "graphite";
    public static final String THEME_MIDNIGHT = "midnight";
    public static final String THEME_FOREST = "forest";
    public static final String THEME_VIOLET = "violet";
    public static final String THEME_CARBON = "carbon";
    public static final String THEME_AMBER = "amber";
    public static final String THEME_CUSTOM = "custom";

    public static final String[] THEMES = {
            THEME_GRAPHITE, THEME_MIDNIGHT, THEME_FOREST, THEME_VIOLET, THEME_CARBON,
            THEME_AMBER, THEME_CUSTOM};

    public static final class Palette {
        public final int bg, chrome, panel, panelHead, border, borderSoft;
        public final int text, textDim, textFaint;
        public final int accent, accentSoft, onAccent;
        public final int ok, warn, err, input, rowAlt;

        public Palette(int bg, int chrome, int panel, int panelHead, int border, int borderSoft,
                       int text, int textDim, int textFaint, int accent, int accentSoft,
                       int onAccent, int ok, int warn, int err, int input, int rowAlt) {
            this.bg = bg;
            this.chrome = chrome;
            this.panel = panel;
            this.panelHead = panelHead;
            this.border = border;
            this.borderSoft = borderSoft;
            this.text = text;
            this.textDim = textDim;
            this.textFaint = textFaint;
            this.accent = accent;
            this.accentSoft = accentSoft;
            this.onAccent = onAccent;
            this.ok = ok;
            this.warn = warn;
            this.err = err;
            this.input = input;
            this.rowAlt = rowAlt;
        }
    }

    /** The palette the XML resources were authored with; ThemeApplier maps from it. */
    public static final Palette GRAPHITE = new Palette(
            0xFF0A0E13, 0xFF0D1218, 0xFF111821, 0xFF151E29, 0xFF222E3D, 0xFF1A232F,
            0xFFE9F0F8, 0xFF93A5B8, 0xFF66788C, 0xFF4C8DFF, 0xFF1E3355,
            0xFF07121F, 0xFF3DDC97, 0xFFFFC857, 0xFFFF6B6B, 0xFF0B1219, 0xFF0F151D);

    public static final Palette MIDNIGHT = new Palette(
            0xFF060B14, 0xFF0A1020, 0xFF0F1727, 0xFF131D30, 0xFF23334C, 0xFF1A2638,
            0xFFE8EFFA, 0xFF97A7BE, 0xFF6A7A92, 0xFF6AA8FF, 0xFF1C3154,
            0xFF061420, 0xFF3DDC97, 0xFFFFC857, 0xFFFF6B6B, 0xFF0A1220, 0xFF0D1626);

    public static final Palette FOREST = new Palette(
            0xFF070E0C, 0xFF0A1411, 0xFF0F1A17, 0xFF13221E, 0xFF203530, 0xFF182723,
            0xFFE7F4EF, 0xFF93B0A6, 0xFF64827A, 0xFF46D6A0, 0xFF173A30,
            0xFF04140F, 0xFF6FE3B4, 0xFFFFC857, 0xFFFF7A7A, 0xFF0A1512, 0xFF0D1A16);

    public static final Palette VIOLET = new Palette(
            0xFF0B0912, 0xFF0E0B18, 0xFF14101F, 0xFF1A1529, 0xFF2C2540, 0xFF201A2F,
            0xFFF0ECFA, 0xFFA79BC0, 0xFF726889, 0xFF9A7BFF, 0xFF2A2050,
            0xFF0F0722, 0xFF4BE0A8, 0xFFFFC857, 0xFFFF6B6B, 0xFF0E0B18, 0xFF121020);

    public static final Palette CARBON = new Palette(
            0xFF0B0C0D, 0xFF101213, 0xFF16191C, 0xFF1C2024, 0xFF2A3036, 0xFF20252A,
            0xFFECEEF0, 0xFFA3ABB3, 0xFF727C85, 0xFFCDD5DC, 0xFF2E363D,
            0xFF10151A, 0xFF54D6A0, 0xFFF2C14E, 0xFFFF7A7A, 0xFF0E1113, 0xFF13171A);

    public static final Palette AMBER = new Palette(
            0xFF0E0B06, 0xFF14100A, 0xFF1B150D, 0xFF231B11, 0xFF3A2E1D, 0xFF2A2115,
            0xFFF7EFE1, 0xFFBCA98C, 0xFF8B7A61, 0xFFE9A63B, 0xFF3D2C12,
            0xFF1B1002, 0xFF6FD3A4, 0xFFF3D07A, 0xFFFF8070, 0xFF161009, 0xFF1E170E);

    private static final String PREFS = "dns_console_ui";

    public static final String PANEL_RESOLVERS = "resolvers";
    public static final String PANEL_TARGETS = "targets";
    public static final String PANEL_CONFIG = "config";
    public static final String PANEL_RESULTS = "results";
    public static final String PANEL_LOG = "log";

    private final SharedPreferences prefs;

    public UiSettings(Context context) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public String theme() {
        return prefs.getString("theme", THEME_GRAPHITE);
    }

    public void setTheme(String value) {
        prefs.edit().putString("theme", value).apply();
    }

    public int customBg() {
        return prefs.getInt("bg", 0xFF0A0E13);
    }

    public int customPanel() {
        return prefs.getInt("panel", 0xFF111821);
    }

    public int customAccent() {
        return prefs.getInt("accent", 0xFF4C8DFF);
    }

    public void setCustomColors(int bg, int panel, int accent) {
        prefs.edit().putInt("bg", bg).putInt("panel", panel).putInt("accent", accent).apply();
    }

    public float fontScale() {
        return clamp(prefs.getFloat("font_scale", 1f), 0.85f, 1.30f);
    }

    public void setFontScale(float value) {
        prefs.edit().putFloat("font_scale", clamp(value, 0.85f, 1.30f)).apply();
    }

    public String fontFamily() {
        return prefs.getString("font_family", "sans");
    }

    public void setFontFamily(String value) {
        prefs.edit().putString("font_family", value).apply();
    }

    public String fontWeight() {
        return prefs.getString("font_weight", "normal");
    }

    public void setFontWeight(String value) {
        prefs.edit().putString("font_weight", value).apply();
    }

    public String numericFont() {
        return prefs.getString("numeric_font", "mono");
    }

    public void setNumericFont(String value) {
        prefs.edit().putString("numeric_font", value).apply();
    }

    public String iconStyle() {
        return prefs.getString("icons", "dots");
    }

    public void setIconStyle(String value) {
        prefs.edit().putString("icons", value).apply();
    }

    public String density() {
        return prefs.getString("density", "cozy");
    }

    public void setDensity(String value) {
        prefs.edit().putString("density", value).apply();
    }

    public float densityScale() {
        String d = density();
        if ("compact".equals(d)) return 0.6f;
        if ("roomy".equals(d)) return 1.6f;
        return 1f;
    }

    public String animation() {
        return prefs.getString("animation", "standard");
    }

    public void setAnimation(String value) {
        prefs.edit().putString("animation", value).apply();
    }

    public boolean animationsEnabled() {
        return !"off".equals(animation());
    }

    public long animationDuration() {
        String a = animation();
        if ("off".equals(a)) return 0L;
        if ("fast".equals(a)) return 90L;
        if ("slow".equals(a)) return 320L;
        return 170L;
    }

    public Set<String> hiddenPanels() {
        Set<String> stored = prefs.getStringSet("hidden_panels", Collections.<String>emptySet());
        return new HashSet<>(stored);
    }

    public boolean panelVisible(String key) {
        return !hiddenPanels().contains(key);
    }

    public void setPanelVisible(String key, boolean visible) {
        Set<String> hidden = hiddenPanels();
        if (visible) hidden.remove(key);
        else hidden.add(key);
        prefs.edit().putStringSet("hidden_panels", hidden).apply();
    }

    /** Comma-separated panel order used by the phone workspace stack. */
    public String panelOrder() {
        return prefs.getString("panel_order",
                PANEL_CONFIG + "," + PANEL_RESULTS + "," + PANEL_LOG);
    }

    public void setPanelOrder(String value) {
        prefs.edit().putString("panel_order", value).apply();
    }

    public Set<String> orderSet() {
        Set<String> out = new LinkedHashSet<>();
        for (String part : panelOrder().split(",")) {
            if (!part.trim().isEmpty()) out.add(part.trim());
        }
        return out;
    }

    public String presetName() {
        return prefs.getString("test_preset", "balanced");
    }

    public void setPresetName(String value) {
        prefs.edit().putString("test_preset", value).apply();
    }

    public Palette palette() {
        switch (theme()) {
            case THEME_MIDNIGHT:
                return MIDNIGHT;
            case THEME_FOREST:
                return FOREST;
            case THEME_VIOLET:
                return VIOLET;
            case THEME_CARBON:
                return CARBON;
            case THEME_AMBER:
                return AMBER;
            case THEME_CUSTOM:
                return customPalette();
            default:
                return GRAPHITE;
        }
    }

    public static Palette preset(String name) {
        if (THEME_MIDNIGHT.equals(name)) return MIDNIGHT;
        if (THEME_FOREST.equals(name)) return FOREST;
        if (THEME_VIOLET.equals(name)) return VIOLET;
        if (THEME_CARBON.equals(name)) return CARBON;
        if (THEME_AMBER.equals(name)) return AMBER;
        return GRAPHITE;
    }

    /** Derives a readable palette from the three user-picked colors. */
    public Palette customPalette() {
        int bg = customBg();
        int panel = customPanel();
        int accent = customAccent();
        int text = Color.luminance(bg) < 0.5f ? 0xFFF2F6FC : 0xFF0B1117;
        int dim = blend(text, panel, 0.42f);
        int faint = blend(text, panel, 0.64f);
        int border = blend(panel, text, 0.14f);
        int borderSoft = blend(panel, text, 0.08f);
        int head = blend(panel, text, 0.05f);
        int accentSoft = blend(panel, accent, 0.24f);
        int onAccent = Color.luminance(accent) > 0.55f ? 0xFF07121F : 0xFFFFFFFF;
        int input = blend(panel, bg, 0.45f);
        int chrome = blend(bg, 0xFF000000, 0.25f);
        return new Palette(bg, chrome, panel, head, border, borderSoft, text, dim, faint,
                accent, accentSoft, onAccent, 0xFF3DDC97, 0xFFFFC857, 0xFFFF6B6B, input,
                blend(panel, bg, 0.3f));
    }

    public void reset() {
        prefs.edit().clear().apply();
    }

    public static int blend(int from, int to, float amount) {
        float t = clamp(amount, 0f, 1f);
        int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t);
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t);
        return Color.argb(a, r, g, b);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
