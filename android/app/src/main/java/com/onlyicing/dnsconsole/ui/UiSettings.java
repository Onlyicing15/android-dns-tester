package com.onlyicing.dnsconsole.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Persisted appearance and workspace preferences. Every option has a concrete, bounded
 * effect; the app never re-themes resources at runtime (that would break state lists),
 * instead {@link ThemeApplier} repaints the inflated view tree, which is why a theme change
 * needs no Activity recreation.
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

    /** Text categories that get an independent size multiplier. */
    public static final String SCALE_BODY = "body";
    public static final String SCALE_HEADING = "heading";
    public static final String SCALE_METRIC = "metric";
    public static final String SCALE_LOG = "log";
    public static final String[] SCALE_CATEGORIES = {SCALE_BODY, SCALE_HEADING, SCALE_METRIC, SCALE_LOG};

    public static final float FONT_SCALE_MIN = 0.75f;
    /** 3.0x: the accessibility setting on a phone tops out near 2.0, so this goes further. */
    public static final float FONT_SCALE_MAX = 3.00f;
    public static final float CATEGORY_SCALE_MIN = 0.80f;
    public static final float CATEGORY_SCALE_MAX = 2.00f;
    /** Hard ceiling so no combination can request an absurd size. */
    public static final float EFFECTIVE_SCALE_MAX = 3.60f;

    /**
     * Real families available on Android, in addition to any imported font. Ids are stable
     * (they are persisted); labels are only for display.
     */
    public static final String[] FONT_FAMILIES = {
            "sans", "condensed", "light", "medium", "black", "serif", "mono",
            "serif-mono", "casual", "cursive", "smallcaps", "custom"};

    public static final String[] ICON_STYLES = {"dots", "squares", "rings", "bars", "diamonds"};
    public static final String[] ANIMATIONS = {"off", "fast", "standard", "slow"};
    public static final String[] RTL_MODES = {"auto", "ltr", "rtl"};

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

    /** Typefaces are expensive; resolve each family once per process. */
    private static final Map<String, Typeface> TYPEFACE_CACHE = new HashMap<>();

    private final SharedPreferences prefs;
    private final Context context;

    public UiSettings(Context context) {
        this.context = context.getApplicationContext();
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
        return clamp(prefs.getFloat("font_scale", 1f), FONT_SCALE_MIN, FONT_SCALE_MAX);
    }

    public void setFontScale(float value) {
        prefs.edit().putFloat("font_scale", clamp(value, FONT_SCALE_MIN, FONT_SCALE_MAX)).apply();
    }

    /** Per-category multiplier applied on top of {@link #fontScale()}. */
    public float categoryScale(String category) {
        return clamp(prefs.getFloat("scale_" + category, 1f), CATEGORY_SCALE_MIN, CATEGORY_SCALE_MAX);
    }

    public void setCategoryScale(String category, float value) {
        prefs.edit().putFloat("scale_" + category,
                clamp(value, CATEGORY_SCALE_MIN, CATEGORY_SCALE_MAX)).apply();
    }

    /** Final multiplier used for one text category, clamped to a readable maximum. */
    public float effectiveScale(String category) {
        return Math.min(EFFECTIVE_SCALE_MAX, fontScale() * categoryScale(category));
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

    /** Duration in milliseconds; 0 when animations are disabled. */
    public long animationDuration() {
        switch (animation()) {
            case "off": return 0L;
            case "fast": return 80L;
            case "slow": return 300L;
            default: return 150L;
        }
    }

    public String rtlMode() {
        return prefs.getString("rtl", "auto");
    }

    public void setRtlMode(String value) {
        prefs.edit().putString("rtl", value).apply();
    }

    /** True when the workspace should lay out right-to-left. */
    public boolean isRtl() {
        String mode = rtlMode();
        if ("rtl".equals(mode)) return true;
        if ("ltr".equals(mode)) return false;
        return context.getResources().getConfiguration().getLayoutDirection()
                == android.view.View.LAYOUT_DIRECTION_RTL;
    }

    public String customFontPath() {
        return prefs.getString("custom_font_path", "");
    }

    public String customFontName() {
        return prefs.getString("custom_font_name", "");
    }

    public void setCustomFont(String path, String name) {
        prefs.edit().putString("custom_font_path", path == null ? "" : path)
                .putString("custom_font_name", name == null ? "" : name).apply();
        TYPEFACE_CACHE.clear();
    }

    public boolean hasCustomFont() {
        String path = customFontPath();
        return !path.isEmpty() && new File(path).isFile();
    }

    /**
     * Resolves a font family id to a usable typeface. A missing or unreadable imported font
     * falls back to the system sans face instead of crashing or silently blanking text.
     */
    public Typeface typeface(String familyId, int style) {
        String id = familyId == null ? "sans" : familyId;
        String cacheKey = id + "#" + style;
        synchronized (TYPEFACE_CACHE) {
            Typeface cached = TYPEFACE_CACHE.get(cacheKey);
            if (cached != null) return cached;
            Typeface resolved = resolve(id, style);
            TYPEFACE_CACHE.put(cacheKey, resolved);
            return resolved;
        }
    }

    private Typeface resolve(String id, int style) {
        switch (id) {
            case "condensed": return Typeface.create("sans-serif-condensed", style);
            case "light": return Typeface.create("sans-serif-light", style);
            case "medium": return Typeface.create("sans-serif-medium", style);
            case "black": return Typeface.create("sans-serif-black", style);
            case "serif": return Typeface.create(Typeface.SERIF, style);
            case "mono": return Typeface.create(Typeface.MONOSPACE, style);
            case "serif-mono": return Typeface.create("serif-monospace", style);
            case "casual": return Typeface.create("casual", style);
            case "cursive": return Typeface.create("cursive", style);
            case "smallcaps": return Typeface.create("sans-serif-smallcaps", style);
            case "custom": {
                String path = customFontPath();
                try {
                    if (!path.isEmpty() && new File(path).isFile()) {
                        Typeface custom = Typeface.createFromFile(path);
                        if (custom != null) return Typeface.create(custom, style);
                    }
                } catch (RuntimeException ignored) {
                    // corrupt or unsupported font file: fall through to the system face
                }
                return Typeface.create(Typeface.SANS_SERIF, style);
            }
            default: return Typeface.create(Typeface.SANS_SERIF, style);
        }
    }

    public Typeface bodyTypeface() {
        return typeface(fontFamily(), "bold".equals(fontWeight()) ? Typeface.BOLD : Typeface.NORMAL);
    }

    public Typeface numericTypeface() {
        return typeface(numericFont(), Typeface.NORMAL);
    }

    public static String fontLabel(String id) {
        switch (id) {
            case "sans": return "System";
            case "condensed": return "Condensed";
            case "light": return "Light";
            case "medium": return "Medium";
            case "black": return "Black";
            case "serif": return "Serif";
            case "mono": return "Mono";
            case "serif-mono": return "Serif mono";
            case "casual": return "Casual";
            case "cursive": return "Cursive";
            case "smallcaps": return "Small caps";
            case "custom": return "Imported…";
            default: return id;
        }
    }

    /** Icons the app can draw, as a list of style ids the user can pick. */
    public String[] iconStyles() {
        return ICON_STYLES.clone();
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

    /** Last network path the user selected, persisted so a restart keeps the choice. */
    public String networkPath() {
        return prefs.getString("network_path", "AUTO");
    }

    public void setNetworkPath(String value) {
        prefs.edit().putString("network_path", value).apply();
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
        int text = contrastText(bg);
        int dim = blend(text, panel, 0.42f);
        int faint = blend(text, panel, 0.64f);
        int border = blend(panel, text, 0.14f);
        int borderSoft = blend(panel, text, 0.08f);
        int head = blend(panel, text, 0.05f);
        int accentSoft = blend(panel, accent, 0.24f);
        int onAccent = contrastText(accent);
        int input = blend(panel, bg, 0.45f);
        int chrome = blend(bg, 0xFF000000, 0.25f);
        return new Palette(bg, chrome, panel, head, border, borderSoft, text, dim, faint,
                accent, accentSoft, onAccent, 0xFF3DDC97, 0xFFFFC857, 0xFFFF6B6B, input,
                blend(panel, bg, 0.3f));
    }

    /** Picks a readable foreground for a background instead of assuming dark or light. */
    public static int contrastText(int background) {
        double luminance = relativeLuminance(background);
        return luminance > 0.5 ? 0xFF0B1117 : 0xFFF2F6FC;
    }

    /** WCAG relative luminance, used for contrast-derived text and icon colors. */
    public static double relativeLuminance(int color) {
        double r = channel(Color.red(color));
        double g = channel(Color.green(color));
        double b = channel(Color.blue(color));
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double channel(int value) {
        double c = value / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    public void reset() {
        prefs.edit().clear().apply();
        TYPEFACE_CACHE.clear();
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

    static String normalizeLabel(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
