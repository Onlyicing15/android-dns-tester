package com.onlyicing.dnsconsole.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.onlyicing.dnsconsole.R;

import java.util.Locale;

/**
 * Customization hub. Every control takes effect immediately: it persists the setting, asks
 * the Activity to repaint its live view tree, and rebuilds this dialog so its own preview
 * and colours match. Nothing here recreates the Activity, which is why an open dialog,
 * the navigation rail and the workspace change theme together.
 */
public final class SettingsDialog extends Dialog {

    public interface Listener {
        /** The appearance changed; repaint the app without recreating the Activity. */
        default void onAppearanceChanged() {
        }

        default void onDismiss() {
        }

        /** The user asked to import a font file; the Activity opens a document picker. */
        default void onRequestFont(SettingsDialog dialog) {
        }
    }

    private static final String SAMPLE_FA = "\u062c\u0633\u062a\u062c\u0648\u06cc \u0633\u0631\u06cc\u0639\u200c\u062a\u0631\u06cc\u0646 DNS";
    private static final String SAMPLE_AR = "\u0645\u0642\u0627\u0631\u0646\u0629 \u0633\u0631\u0639\u0629 \u0627\u0644\u0627\u062a\u0635\u0627\u0644";

    private final UiSettings settings;
    private final Listener listener;
    private final Context ctx;
    private ScrollView scroller;
    private LinearLayout content;

    public SettingsDialog(Context context, UiSettings settings, Listener listener) {
        super(context);
        this.settings = settings;
        this.listener = listener == null ? new Listener() {
        } : listener;
        this.ctx = context;
        setTitle("Customization");
    }

    @Override
    protected void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        scroller = new ScrollView(getContext());
        scroller.setId(R.id.settings_root);
        scroller.setFillViewport(true);
        content = Widgets.column(getContext());
        content.setPadding(Widgets.dp(ctx, 12), Widgets.dp(ctx, 10),
                Widgets.dp(ctx, 12), Widgets.dp(ctx, 16));
        scroller.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroller);
        build();
        applyPalette();
        Window window = getWindow();
        if (window != null) {
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (getContext().getResources().getDisplayMetrics().widthPixels * 0.96f);
            params.height = (int) (getContext().getResources().getDisplayMetrics().heightPixels * 0.92f);
            window.setAttributes(params);
            Anim.windowEnter(window, settings.animationDuration());
        }
    }

    private void applyPalette() {
        UiSettings.Palette palette = settings.palette();
        Window window = getWindow();
        if (window != null) window.setBackgroundDrawable(new ColorDrawable(palette.bg));
        content.setBackgroundColor(palette.bg);
        ThemeApplier.applyAppearance(content, settings);
    }

    private void build() {
        UiSettings.Palette p = settings.palette();
        content.addView(preview(p));
        content.addView(sectionHeader("Theme", p));
        content.addView(themeChips(p));
        content.addView(sectionHeader("Custom colors", p));
        content.addView(customColors(p));
        content.addView(sectionHeader("Font", p));
        content.addView(fontControls(p));
        content.addView(sectionHeader("Text size", p));
        // 0.75x–3.00x in 0.1 steps: past the accessibility slider's own maximum.
        content.addView(scaleControl("All text", null, UiSettings.FONT_SCALE_MIN,
                UiSettings.FONT_SCALE_MAX, settings.fontScale(), 0.1f, p));
        content.addView(categoryControl(UiSettings.SCALE_BODY, "Body text", p));
        content.addView(categoryControl(UiSettings.SCALE_HEADING, "Headings & nav", p));
        content.addView(categoryControl(UiSettings.SCALE_METRIC, "Numbers & metrics", p));
        content.addView(categoryControl(UiSettings.SCALE_LOG, "Log text", p));
        content.addView(sectionHeader("Weight & numeric face", p));
        content.addView(weightControls(p));
        content.addView(sectionHeader("Icons", p));
        content.addView(iconControls(p));
        content.addView(sectionHeader("Animation & direction", p));
        content.addView(animationControls(p));
        content.addView(directionControls(p));
        content.addView(densityControls(p));
        content.addView(sectionHeader("Workspace panels", p));
        content.addView(panelControls(p));
        content.addView(sectionHeader("Reset", p));
        content.addView(resetControl(p));
    }

    private View preview(UiSettings.Palette p) {
        LinearLayout card = Widgets.column(getContext());
        card.setPadding(Widgets.dp(ctx, 10), Widgets.dp(ctx, 8),
                Widgets.dp(ctx, 10), Widgets.dp(ctx, 8));
        card.setBackground(rounded(p.panel, p.border));

        TextView label = Widgets.text(getContext(), "LIVE PREVIEW", 8f, p.textFaint);
        label.setLetterSpacing(0.12f);
        card.addView(label);

        TextView heading = Widgets.text(getContext(), "DNS BENCH", 12f, p.text);
        heading.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        TextView headingBody = Widgets.text(getContext(), "  ·  ready · 3/11 resolvers", 9f, p.textDim);
        LinearLayout titleRow = Widgets.row(getContext());
        titleRow.addView(heading);
        titleRow.addView(headingBody);
        card.addView(titleRow);

        TextView metrics = Widgets.text(getContext(), "Cloudflare  ·  12.4 ms  ·  p95 18.2  ·  0% loss", 10f, p.accent);
        card.addView(metrics);

        TextView persian = Widgets.text(getContext(), SAMPLE_FA, 11f, p.text);
        persian.setTextDirection(View.TEXT_DIRECTION_RTL);
        persian.setGravity(Gravity.END);
        card.addView(persian);

        TextView arabic = Widgets.text(getContext(), SAMPLE_AR, 9.5f, p.textDim);
        arabic.setTextDirection(View.TEXT_DIRECTION_RTL);
        arabic.setGravity(Gravity.END);
        card.addView(arabic);

        LinearLayout chips = Widgets.row(getContext());
        chips.setPadding(0, Widgets.dp(ctx, 6), 0, 0);
        chips.addView(chip("CHIP ON", true, p));
        TextView off = chip("CHIP OFF", false, p);
        LinearLayout.LayoutParams offParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        offParams.leftMargin = Widgets.dp(ctx, 4);
        chips.addView(off, offParams);
        TextView action = Widgets.action(getContext(), "RUN TEST", p.onAccent);
        action.setBackgroundResource(R.drawable.bg_button_primary);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionParams.leftMargin = Widgets.dp(ctx, 6);
        chips.addView(action, actionParams);
        card.addView(chips);
        return card;
    }

    private TextView chip(String text, boolean on, UiSettings.Palette p) {
        return Widgets.chip(getContext(), text, on, p.accent, p.textDim);
    }

    private View sectionHeader(String title, UiSettings.Palette p) {
        TextView header = Widgets.text(getContext(), title, 9.5f, p.textDim);
        header.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC));
        header.setPadding(0, Widgets.dp(ctx, 12), 0, Widgets.dp(ctx, 4));
        return header;
    }

    private View themeChips(UiSettings.Palette p) {
        LinearLayout wrap = Widgets.column(getContext());
        LinearLayout row = null;
        int perRow = 4;
        for (int i = 0; i < UiSettings.THEMES.length; i++) {
            final String id = UiSettings.THEMES[i];
            if (i % perRow == 0) {
                row = Widgets.row(getContext());
                row.setPadding(0, 0, 0, Widgets.dp(ctx, 4));
                wrap.addView(row);
            }
            TextView chip = Widgets.chip(getContext(), id, settings.theme().equals(id),
                    p.accent, p.textDim);
            chip.setTag(id);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    settings.setTheme((String) v.getTag());
                    changed("Theme · " + v.getTag());
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Widgets.dp(ctx, 4);
            row.addView(chip, params);
        }
        return wrap;
    }

    private View customColors(UiSettings.Palette p) {
        LinearLayout section = Widgets.column(getContext());
        final EditText bg = colorField("#" + hex(p.bg));
        final EditText panel = colorField("#" + hex(p.panel));
        final EditText accent = colorField("#" + hex(p.accent));
        section.addView(colorRow("Background", bg));
        section.addView(colorRow("Panel", panel));
        section.addView(colorRow("Accent", accent));
        TextView apply = Widgets.action(getContext(), "Apply custom palette", p.onAccent);
        apply.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int bgColor = parseHex(bg.getText().toString());
                int panelColor = parseHex(panel.getText().toString());
                int accentColor = parseHex(accent.getText().toString());
                if (bgColor == 0 || panelColor == 0 || accentColor == 0) {
                    toast("Use #RGB or #RRGGBB values");
                    return;
                }
                settings.setCustomColors(bgColor, panelColor, accentColor);
                settings.setTheme(UiSettings.THEME_CUSTOM);
                changed("Custom palette applied");
            }
        });
        section.addView(apply);
        return section;
    }

    private EditText colorField(String value) {
        UiSettings.Palette p = settings.palette();
        EditText field = Widgets.field(getContext(), "#RRGGBB", p.text, p.textFaint);
        field.setText(value);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        return field;
    }

    private View colorRow(String label, EditText field) {
        UiSettings.Palette p = settings.palette();
        LinearLayout row = Widgets.row(getContext());
        row.setPadding(0, Widgets.dp(ctx, 2), 0, Widgets.dp(ctx, 2));
        TextView text = Widgets.text(getContext(), label, 10f, p.textDim);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(field, new LinearLayout.LayoutParams(Widgets.dp(ctx, 110),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private View fontControls(UiSettings.Palette p) {
        LinearLayout section = Widgets.column(getContext());
        LinearLayout row = null;
        int index = 0;
        for (final String id : UiSettings.FONT_FAMILIES) {
            if (index % 3 == 0) {
                row = Widgets.row(getContext());
                row.setPadding(0, 0, 0, Widgets.dp(ctx, 4));
                section.addView(row);
            }
            String label = "custom".equals(id) && settings.hasCustomFont()
                    ? settings.customFontName() : UiSettings.fontLabel(id);
            TextView chip = Widgets.chip(getContext(), label, settings.fontFamily().equals(id),
                    p.accent, p.textDim);
            chip.setTag(id);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    settings.setFontFamily((String) v.getTag());
                    if ("custom".equals(v.getTag()) && !settings.hasCustomFont()) {
                        listener.onRequestFont(SettingsDialog.this);
                    }
                    changed("Font · " + UiSettings.fontLabel((String) v.getTag()));
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Widgets.dp(ctx, 4);
            row.addView(chip, params);
            index++;
        }
        TextView importFont = Widgets.action(getContext(),
                settings.hasCustomFont() ? "Replace imported font…" : "Import TTF / OTF…", p.text);
        importFont.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onRequestFont(SettingsDialog.this);
            }
        });
        section.addView(importFont);
        return section;
    }

    private View scaleControl(String label, String category, float min, float max,
                              float current, float step, UiSettings.Palette p) {
        LinearLayout row = Widgets.row(getContext());
        row.setPadding(0, Widgets.dp(ctx, 2), 0, Widgets.dp(ctx, 2));
        TextView title = Widgets.text(getContext(), label, 10f, p.text);
        row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final float[] value = {current};
        final TextView readout = Widgets.text(getContext(),
                String.format(Locale.US, "%.2f×", current), 10f, p.accent);
        readout.setGravity(Gravity.CENTER);
        readout.setMinWidth(Widgets.dp(ctx, 54));

        LinearLayout stepper = Widgets.row(getContext());
        TextView minus = Widgets.chip(getContext(), "−", false, p.accent, p.textDim);
        TextView plus = Widgets.chip(getContext(), "+", false, p.accent, p.textDim);
        stepper.addView(minus);
        stepper.addView(readout);
        stepper.addView(plus);
        row.addView(stepper);

        minus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                value[0] = Math.max(min, round(value[0] - step));
                persistCategory(category, value[0]);
                readout.setText(String.format(Locale.US, "%.2f×", value[0]));
                changed(label + " · " + readout.getText());
            }
        });
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                value[0] = Math.min(max, round(value[0] + step));
                persistCategory(category, value[0]);
                readout.setText(String.format(Locale.US, "%.2f×", value[0]));
                changed(label + " · " + readout.getText());
            }
        });
        return row;
    }

    private void persistCategory(String category, float value) {
        if (category == null) settings.setFontScale(value);
        else settings.setCategoryScale(category, value);
    }

    private View categoryControl(String category, String label, UiSettings.Palette p) {
        return scaleControl(label, category, UiSettings.CATEGORY_SCALE_MIN,
                UiSettings.CATEGORY_SCALE_MAX, settings.categoryScale(category), 0.05f, p);
    }

    private View weightControls(UiSettings.Palette p) {
        LinearLayout section = Widgets.column(getContext());
        section.addView(chipRow("Weight", new String[]{"normal", "medium", "bold"},
                settings.fontWeight(), p, new ChipAction() {
                    @Override
                    public void onPick(String id) {
                        settings.setFontWeight(id);
                        changed("Weight · " + id);
                    }
                }));
        section.addView(chipRow("Numeric face", new String[]{"mono", "sans", "serif"},
                settings.numericFont(), p, new ChipAction() {
                    @Override
                    public void onPick(String id) {
                        settings.setNumericFont(id);
                        changed("Numeric face · " + id);
                    }
                }));
        return section;
    }

    private View iconControls(UiSettings.Palette p) {
        LinearLayout section = Widgets.column(getContext());
        LinearLayout row = Widgets.row(getContext());
        for (final String id : UiSettings.ICON_STYLES) {
            TextView chip = Widgets.chip(getContext(), id, settings.iconStyle().equals(id),
                    p.accent, p.textDim);
            IconDrawable icon = new IconDrawable(IconDrawable.styleOf(id),
                    settings.iconStyle().equals(id) ? p.accent : p.textDim);
            int size = Widgets.dp(ctx, 9);
            icon.setBounds(0, 0, size, size);
            chip.setCompoundDrawables(icon, null, null, null);
            chip.setCompoundDrawablePadding(Widgets.dp(ctx, 4));
            chip.setTag(id);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    settings.setIconStyle((String) v.getTag());
                    changed("Icons · " + v.getTag());
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Widgets.dp(ctx, 4);
            row.addView(chip, params);
        }
        section.addView(row);
        section.addView(Widgets.text(getContext(),
                "Icons are drawn from the selected shape in the rail, status dot and buttons.", 8.5f, p.textFaint));
        return section;
    }

    private View animationControls(UiSettings.Palette p) {
        LinearLayout section = Widgets.column(getContext());
        section.addView(chipRow("Animation", UiSettings.ANIMATIONS, settings.animation(), p,
                new ChipAction() {
                    @Override
                    public void onPick(String id) {
                        settings.setAnimation(id);
                        changed("Animation · " + id);
                    }
                }));
        section.addView(Widgets.text(getContext(),
                "Off disables every workspace and dialog transition immediately.", 8.5f, p.textFaint));
        return section;
    }

    private View directionControls(UiSettings.Palette p) {
        LinearLayout section = Widgets.column(getContext());
        section.addView(chipRow("Text direction", UiSettings.RTL_MODES, settings.rtlMode(), p,
                new ChipAction() {
                    @Override
                    public void onPick(String id) {
                        settings.setRtlMode(id);
                        changed("Direction · " + id);
                    }
                }));
        section.addView(Widgets.text(getContext(),
                "RTL lays the workspace out right-to-left and shapes Persian/Arabic text;"
                        + " Auto follows the system language.", 8.5f, p.textFaint));
        return section;
    }

    private View densityControls(UiSettings.Palette p) {
        return chipRow("Density", new String[]{"compact", "cozy", "roomy"}, settings.density(), p,
                new ChipAction() {
                    @Override
                    public void onPick(String id) {
                        settings.setDensity(id);
                        changed("Density · " + id);
                    }
                });
    }

    private View panelControls(UiSettings.Palette p) {
        LinearLayout section = Widgets.column(getContext());
        for (final String key : new String[]{UiSettings.PANEL_CONFIG, UiSettings.PANEL_RESULTS,
                UiSettings.PANEL_LOG}) {
            LinearLayout row = Widgets.row(getContext());
            row.setPadding(0, Widgets.dp(ctx, 2), 0, Widgets.dp(ctx, 2));
            String label = key.substring(0, 1).toUpperCase(Locale.ROOT) + key.substring(1);
            row.addView(Widgets.text(getContext(), label, 10f, p.text),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView toggle = Widgets.chip(getContext(),
                    settings.panelVisible(key) ? "VISIBLE" : "HIDDEN",
                    settings.panelVisible(key), p.ok, p.textDim);
            toggle.setTag(key);
            toggle.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String panel = (String) v.getTag();
                    settings.setPanelVisible(panel, !settings.panelVisible(panel));
                    changed(panel + (settings.panelVisible(panel) ? " visible" : " hidden"));
                }
            });
            row.addView(toggle);
            section.addView(row);
        }
        return section;
    }

    private View resetControl(UiSettings.Palette p) {
        TextView reset = Widgets.action(getContext(), "Reset to defaults", p.err);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settings.reset();
                changed("Settings reset to defaults");
            }
        });
        return reset;
    }

    private interface ChipAction {
        void onPick(String id);
    }

    private View chipRow(String label, String[] ids, String selected, UiSettings.Palette p,
                         final ChipAction action) {
        LinearLayout section = Widgets.column(getContext());
        section.addView(Widgets.text(getContext(), label, 9f, p.textFaint));
        LinearLayout row = Widgets.row(getContext());
        row.setPadding(0, 0, 0, Widgets.dp(ctx, 2));
        for (final String id : ids) {
            TextView chip = Widgets.chip(getContext(), id, selected.equals(id), p.accent, p.textDim);
            chip.setTag(id);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    action.onPick((String) v.getTag());
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Widgets.dp(ctx, 4);
            row.addView(chip, params);
        }
        section.addView(row);
        return section;
    }

    /** Persists, repaints the app instantly and rebuilds the dialog in place. */
    private void changed(String message) {
        listener.onAppearanceChanged();
        refreshState();
        toast(message);
    }

    private void refreshState() {
        if (scroller == null || content == null) return;
        final int scrollY = scroller.getScrollY();
        content.removeAllViews();
        build();
        applyPalette();
        scroller.post(new Runnable() {
            @Override
            public void run() {
                scroller.scrollTo(0, scrollY);
            }
        });
    }

    /** Repaints this dialog after the Activity changed the theme from elsewhere. */
    public void refreshAppearance() {
        refreshState();
    }

    private void toast(String message) {
        Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show();
    }

    private static float round(float value) {
        return Math.round(value * 100f) / 100f;
    }

    private static String hex(int color) {
        return String.format(Locale.US, "%06X", 0xFFFFFF & color);
    }

    private static int parseHex(String value) {
        try {
            String clean = value.trim();
            if (clean.startsWith("#")) clean = clean.substring(1);
            if (clean.length() == 3) {
                clean = "" + clean.charAt(0) + clean.charAt(0) + clean.charAt(1)
                        + clean.charAt(1) + clean.charAt(2) + clean.charAt(2);
            }
            return Color.parseColor("#" + clean);
        } catch (Exception e) {
            return 0;
        }
    }

    private static android.graphics.drawable.Drawable rounded(int fill, int border) {
        android.graphics.drawable.GradientDrawable drawable =
                new android.graphics.drawable.GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(8);
        drawable.setStroke(1, border);
        return drawable;
    }

    @Override
    public void dismiss() {
        super.dismiss();
        listener.onDismiss();
    }
}
