package com.onlyicing.dnsconsole.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.onlyicing.dnsconsole.R;

import java.util.Locale;

/**
 * Customization hub: theme presets and custom colors, font family and scale, font
 * weight, numeric typeface, icon style, workspace panel visibility and order, density
 * and animation style, plus reset.
 */
public final class SettingsDialog extends Dialog {

    public interface Listener {
        void onDismiss();
    }

    private final UiSettings settings;
    private final UiSettings.Palette palette;
    private final Listener listener;
    private final Context ctx;

    public SettingsDialog(Context context, UiSettings settings, final Listener listener) {
        super(context);
        this.settings = settings;
        this.palette = settings.palette();
        this.listener = listener;
        this.ctx = context;
        setTitle("Customization");
    }

    @Override
    protected void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildContent());
        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(palette.bg));
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (getContext().getResources().getDisplayMetrics().widthPixels * 0.96f);
            params.height = (int) (getContext().getResources().getDisplayMetrics().heightPixels * 0.92f);
            window.setAttributes(params);
        }
    }

    private View buildContent() {
        LinearLayout root = Widgets.column(getContext());
        root.setId(R.id.settings_root);
        root.setBackgroundColor(palette.bg);
        int pad = Widgets.dp(getContext(), 12);
        root.setPadding(pad, pad, pad, pad);

        root.addView(buildSectionHeader("Themes", palette));
        for (String id : UiSettings.THEMES) {
            if ("custom".equals(id)) continue;
            root.addView(buildThemeChip(id, palette));
        }

        root.addView(buildSectionHeader("Custom colors", palette));
        root.addView(buildCustomColors());

        root.addView(buildSectionHeader("Font family & scale", palette));
        root.addView(buildFontControls());

        root.addView(buildSectionHeader("Font weight & numeric typeface", palette));
        root.addView(buildWeightAndNumeric());

        root.addView(buildSectionHeader("Icon style", palette));
        root.addView(buildIconControls());

        root.addView(buildSectionHeader("Workspace panels", palette));
        root.addView(buildPanelControls());

        root.addView(buildSectionHeader("Density & animations", palette));
        root.addView(buildDensityAndAnimation());

        root.addView(buildReset());
        return root;
    }

    private View buildSectionHeader(String title, UiSettings.Palette p) {
        TextView header = Widgets.text(getContext(), title, 10.5f, p.textDim);
        header.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC));
        header.setPadding(0, Widgets.dp(getContext(), 10), 0, Widgets.dp(getContext(), 3));
        return header;
    }

    private View buildThemeChip(String id, UiSettings.Palette p) {
        TextView chip = Widgets.chip(getContext(), id, settings.theme().equals(id),
                p.accent, p.textDim);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                settings.setTheme((String) v.getTag());
                refreshState();
                toast("Theme set to " + (String) v.getTag());
            }
        });
        chip.setTag(id);
        return chip;
    }

    private View buildCustomColors() {
        LinearLayout section = Widgets.column(getContext());
        int pad = Widgets.dp(getContext(), 10);
        section.setPadding(pad, pad, pad, 0);
        section.addView(Widgets.text(getContext(), "Background", 9.5f, palette.textFaint));
        final EditText bg = Widgets.field(getContext(), "#0A0E13", palette.text, palette.textFaint);
        bg.setText(String.format("#%06X", 0xFFFFFF & palette.bg));
        bg.setPadding(Widgets.dp(getContext(), 6), 0, Widgets.dp(getContext(), 6), 0);
        section.addView(bg);
        section.addView(Widgets.text(getContext(), "Panel surface", 9.5f, palette.textFaint));
        final EditText panel = Widgets.field(getContext(), "#111821", palette.text, palette.textFaint);
        panel.setText(String.format("#%06X", 0xFFFFFF & palette.panel));
        panel.setPadding(Widgets.dp(getContext(), 6), 0, Widgets.dp(getContext(), 6), 0);
        section.addView(panel);
        section.addView(Widgets.text(getContext(), "Accent", 9.5f, palette.textFaint));
        final EditText accent = Widgets.field(getContext(), "#4C8DFF", palette.text, palette.textFaint);
        accent.setText(String.format("#%06X", 0xFFFFFF & palette.accent));
        accent.setPadding(Widgets.dp(getContext(), 6), 0, Widgets.dp(getContext(), 6), 0);
        section.addView(accent);
        section.addView(Widgets.action(getContext(), "Apply custom colors", palette.onAccent));
        section.getChildAt(section.getChildCount() - 1).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int bgColor = parseHex(bg.getText().toString());
                int panelColor = parseHex(panel.getText().toString());
                int accentColor = parseHex(accent.getText().toString());
                if (bgColor == 0) bgColor = 0xFF0A0E13;
                if (panelColor == 0) panelColor = 0xFF111821;
                if (accentColor == 0) accentColor = 0xFF4C8DFF;
                settings.setCustomColors(bgColor, panelColor, accentColor);
                refreshState();
                toast("Custom colors applied");
            }
        });
        return section;
    }

    private View buildFontControls() {
        LinearLayout section = Widgets.column(getContext());
        int pad = Widgets.dp(getContext(), 10);
        section.setPadding(pad, pad, pad, 0);
        section.addView(Widgets.text(getContext(), "Font family", 9.5f, palette.textFaint));
        LinearLayout family = Widgets.row(getContext());
        family.setGravity(android.view.Gravity.CENTER_VERTICAL);
        family.setPadding(0, 0, 0, Widgets.dp(getContext(), 6));
        for (String familyId : new String[]{"sans", "serif", "mono"}) {
            TextView chip = Widgets.chip(getContext(), familyId, settings.fontFamily().equals(familyId),
                    palette.accent, palette.textDim);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    settings.setFontFamily((String) v.getTag());
                    refreshState();
                    toast("Font family: " + (String) v.getTag());
                }
            });
            chip.setTag(familyId);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Widgets.dp(getContext(), 26));
            params.rightMargin = Widgets.dp(getContext(), 4);
            family.addView(chip, params);
        }
        section.addView(family);

        section.addView(Widgets.text(getContext(), "Text size (0.85–1.30)", 9.5f, palette.textFaint));
        final EditText scale = Widgets.field(getContext(), String.format("%.2f", settings.fontScale()),
                palette.text, palette.textFaint);
        scale.setText(String.format(Locale.US, "%.2f", settings.fontScale()));
        scale.setInputType(android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                | android.text.InputType.TYPE_CLASS_NUMBER);
        scale.setWidth(Widgets.dp(getContext(), 60));
        scale.setPadding(Widgets.dp(getContext(), 6), 0, Widgets.dp(getContext(), 6), 0);
        section.addView(scale);
        section.addView(Widgets.action(getContext(), "Apply text size", palette.onAccent));
        section.getChildAt(section.getChildCount() - 1).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    float value = Float.parseFloat(scale.getText().toString());
                    float clamped = Math.max(0.85f, Math.min(1.30f, value));
                    settings.setFontScale(clamped);
                    refreshState();
                    toast("Text size: " + clamped);
                } catch (NumberFormatException e) {
                    toast("Enter a number 0.85–1.30");
                }
            }
        });
        return section;
    }

    private View buildWeightAndNumeric() {
        LinearLayout section = Widgets.column(getContext());
        int pad = Widgets.dp(getContext(), 10);
        section.setPadding(pad, pad, pad, 0);

        LinearLayout weightRow = Widgets.row(getContext());
        weightRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        weightRow.setPadding(0, 0, 0, Widgets.dp(getContext(), 6));
        section.addView(Widgets.text(getContext(), "Weight", 9.5f, palette.textFaint));
        for (String weightId : new String[]{"normal", "medium", "bold"}) {
            TextView chip = Widgets.chip(getContext(), weightId, settings.fontWeight().equals(weightId),
                    palette.accent, palette.textDim);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    settings.setFontWeight((String) v.getTag());
                    refreshState();
                    toast("Weight: " + (String) v.getTag());
                }
            });
            chip.setTag(weightId);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Widgets.dp(getContext(), 26));
            params.rightMargin = Widgets.dp(getContext(), 4);
            weightRow.addView(chip, params);
        }
        section.addView(weightRow);

        LinearLayout numericRow = Widgets.row(getContext());
        numericRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        numericRow.setPadding(0, Widgets.dp(getContext(), 8), 0, 0);
        section.addView(Widgets.text(getContext(), "Numeric font", 9.5f, palette.textFaint));
        for (String numericId : new String[]{"mono", "sans"}) {
            TextView chip = Widgets.chip(getContext(), numericId, settings.numericFont().equals(numericId),
                    palette.accent, palette.textDim);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    settings.setNumericFont((String) v.getTag());
                    refreshState();
                    toast("Numeric font: " + (String) v.getTag());
                }
            });
            chip.setTag(numericId);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Widgets.dp(getContext(), 26));
            params.rightMargin = Widgets.dp(getContext(), 4);
            numericRow.addView(chip, params);
        }
        section.addView(numericRow);
        return section;
    }

    private View buildIconControls() {
        LinearLayout section = Widgets.column(getContext());
        int pad = Widgets.dp(getContext(), 10);
        section.setPadding(pad, pad, pad, 0);
        LinearLayout row = Widgets.row(getContext());
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, 0, 0, Widgets.dp(getContext(), 6));
        for (String iconId : new String[]{"dots", "squares"}) {
            TextView chip = Widgets.chip(getContext(), iconId, settings.iconStyle().equals(iconId),
                    palette.accent, palette.textDim);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    settings.setIconStyle((String) v.getTag());
                    refreshState();
                    toast("Icons: " + (String) v.getTag());
                }
            });
            chip.setTag(iconId);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Widgets.dp(getContext(), 26));
            params.rightMargin = Widgets.dp(getContext(), 4);
            row.addView(chip, params);
        }
        section.addView(row);
        return section;
    }

    private View buildPanelControls() {
        LinearLayout section = Widgets.column(getContext());
        int pad = Widgets.dp(getContext(), 10);
        section.setPadding(pad, pad, pad, 0);
        LinearLayout rows = new LinearLayout(getContext());
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        for (String key : new String[]{UiSettings.PANEL_CONFIG, UiSettings.PANEL_RESULTS, UiSettings.PANEL_LOG}) {
            LinearLayout row = Widgets.row(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, Widgets.dp(getContext(), 2), 0, Widgets.dp(getContext(), 2));
            String label = key.substring(0, 1).toUpperCase(Locale.ROOT) + key.substring(1);
            TextView text = Widgets.text(getContext(), label, 10.5f, palette.text);
            text.setPadding(Widgets.dp(getContext(), 2), 0, Widgets.dp(getContext(), 8), 0);
            row.addView(text, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView toggle = Widgets.chip(getContext(),
                    settings.panelVisible(key) ? "VISIBLE" : "HIDDEN",
                    settings.panelVisible(key), palette.ok, palette.textDim);
            toggle.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    settings.setPanelVisible((String) v.getTag(), !settings.panelVisible((String) v.getTag()));
                    refreshState();
                    toast((String) v.getTag() + " " + (settings.panelVisible((String) v.getTag()) ? "visible" : "hidden"));
                }
            });
            toggle.setTag(key);
            rows.addView(row);
        }
        section.addView(rows);
        section.addView(Widgets.text(getContext(), "Panel order (comma-separated keys)", 9.5f, palette.textFaint));
        final EditText order = Widgets.field(getContext(), "config,results,log",
                palette.text, palette.textFaint);
        order.setText(settings.panelOrder());
        order.setPadding(Widgets.dp(getContext(), 6), 0, Widgets.dp(getContext(), 6), 0);
        order.setWidth(Widgets.dp(getContext(), 200));
        section.addView(order);
        section.addView(Widgets.action(getContext(), "Apply order", palette.onAccent));
        section.getChildAt(section.getChildCount() - 1).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String value = order.getText().toString();
                if (value.contains(",")) {
                    settings.setPanelOrder(value);
                    refreshState();
                    toast("Panel order applied");
                } else {
                    toast("Enter keys separated by commas");
                }
            }
        });
        return section;
    }

    private View buildDensityAndAnimation() {
        LinearLayout section = Widgets.column(getContext());
        int pad = Widgets.dp(getContext(), 10);
        section.setPadding(pad, pad, pad, 0);
        LinearLayout densityRow = Widgets.row(getContext());
        densityRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        densityRow.setPadding(0, 0, 0, Widgets.dp(getContext(), 6));
        section.addView(Widgets.text(getContext(), "Density", 9.5f, palette.textFaint));
        for (String densityId : new String[]{"compact", "cozy", "roomy"}) {
            TextView chip = Widgets.chip(getContext(), densityId, settings.density().equals(densityId),
                    palette.accent, palette.textDim);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    settings.setDensity((String) v.getTag());
                    refreshState();
                    toast("Density: " + (String) v.getTag());
                }
            });
            chip.setTag(densityId);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Widgets.dp(getContext(), 26));
            params.rightMargin = Widgets.dp(getContext(), 4);
            densityRow.addView(chip, params);
        }
        section.addView(densityRow);
        LinearLayout animRow = Widgets.row(getContext());
        animRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        animRow.setPadding(0, Widgets.dp(getContext(), 8), 0, 0);
        section.addView(Widgets.text(getContext(), "Animation", 9.5f, palette.textFaint));
        for (String animId : new String[]{"off", "fast", "standard", "slow"}) {
            TextView chip = Widgets.chip(getContext(), animId, settings.animation().equals(animId),
                    palette.accent, palette.textDim);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    settings.setAnimation((String) v.getTag());
                    refreshState();
                    toast("Animation: " + (String) v.getTag());
                }
            });
            chip.setTag(animId);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Widgets.dp(getContext(), 26));
            params.rightMargin = Widgets.dp(getContext(), 4);
            animRow.addView(chip, params);
        }
        section.addView(animRow);
        return section;
    }

    private View buildReset() {
        LinearLayout section = Widgets.column(getContext());
        int pad = Widgets.dp(getContext(), 10);
        section.setPadding(pad, pad, pad, 0);
        TextView reset = Widgets.action(getContext(), "Reset to defaults", palette.err);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                settings.reset();
                refreshState();
                toast("Settings reset to defaults");
            }
        });
        section.addView(reset);
        return section;
    }

    private void refreshState() {
        View root = getWindow().getDecorView();
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            group.removeAllViews();
            group.addView(buildContent());
        }
    }

    private void toast(String message) {
        Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show();
    }

    private static int parseHex(String value) {
        try {
            String clean = value.trim();
            if (clean.startsWith("#")) clean = clean.substring(1);
            return Color.parseColor("#" + clean);
        } catch (Exception e) {
            return 0;
        }
    }
}
