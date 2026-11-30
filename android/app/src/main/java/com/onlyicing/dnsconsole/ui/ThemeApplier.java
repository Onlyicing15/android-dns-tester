package com.onlyicing.dnsconsole.ui;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.onlyicing.dnsconsole.R;

/**
 * Repaints the inflated view tree from a {@link UiSettings.Palette}. Drawable roles
 * are remembered on the view so repeated passes (for example after the run state
 * changes a chip color) stay in the chosen theme.
 */
public final class ThemeApplier {

    private static final int ROLE_NONE = 0;
    private static final int ROLE_TEXT = 1;
    private static final int ROLE_DIM = 2;
    private static final int ROLE_FAINT = 3;
    private static final int ROLE_ACCENT = 4;
    private static final int ROLE_ON_ACCENT = 5;
    private static final int ROLE_OK = 6;
    private static final int ROLE_WARN = 7;
    private static final int ROLE_ERR = 8;

    private static final int BG_NONE = 0;
    private static final int BG_PANEL = 1;
    private static final int BG_HEAD = 2;
    private static final int BG_INPUT = 3;
    private static final int BG_ACCENT_SOFT = 4;
    private static final int BG_PRIMARY = 5;
    private static final int BG_GHOST = 6;
    private static final int BG_BG = 7;
    private static final int BG_CHROME = 8;
    private static final int BG_BORDER = 9;
    private static final int BG_CHIP_OFF = 10;
    private static final int BG_ACCENT = 11;

    private ThemeApplier() {}

    public static void applyFull(Activity activity, UiSettings settings) {
        applyNode((View) activity.findViewById(android.R.id.content), settings);
        applyDensity(activity, settings);
        activity.getWindow().setBackgroundDrawable(new ColorDrawable(settings.palette().bg));
    }

    public static void applyAppearance(View root, UiSettings settings) {
        applyNode(root, settings);
    }

    private static void applyNode(View view, UiSettings settings) {
        UiSettings.Palette p = settings.palette();
        Drawable bg = view.getBackground();
        if (bg != null) {
            Integer role = (Integer) view.getTag(R.id.tag_bg_role);
            int bgRole = role == null ? inferBackgroundRole(view, bg, p) : role;
            if (bgRole != BG_NONE) {
                view.setTag(R.id.tag_bg_role, bgRole);
                view.setBackground(replaceBackground(bgRole, p, view));
            }
        }
        if (view instanceof CompoundButton) {
            ((CompoundButton) view).setButtonTintList(ColorStateList.valueOf(p.accent));
        }
        if (view instanceof ProgressBar) {
            ProgressBar bar = (ProgressBar) view;
            bar.setProgressTintList(ColorStateList.valueOf(p.accent));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(p.borderSoft));
        }
        if (view instanceof EditText) {
            ((EditText) view).setHintTextColor(p.textFaint);
        }
        if (view instanceof ImageView) {
            ((ImageView) view).setImageTintList(ColorStateList.valueOf(p.textDim));
        }
        applyTextView(view, p, settings);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                applyNode(group.getChildAt(i), settings);
            }
        }
    }

    private static void applyTextView(View view, UiSettings.Palette p, UiSettings settings) {
        if (!(view instanceof TextView)) return;
        TextView text = (TextView) view;
        Integer roleTag = (Integer) text.getTag(R.id.tag_theme_role);
        int role = roleTag == null ? textRole(text) : roleTag;
        if (role != ROLE_NONE) {
            text.setTag(R.id.tag_theme_role, role);
            text.setTextColor(roleColor(role, p));
        }
        Float base = (Float) text.getTag(R.id.tag_base_text_size);
        if (base == null) {
            base = text.getTextSize();
            text.setTag(R.id.tag_base_text_size, base);
        }
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * settings.fontScale());
        Boolean mono = (Boolean) text.getTag(R.id.tag_original_mono);
        if (mono == null) {
            mono = text.getTypeface() != null && text.getTypeface().equals(android.graphics.Typeface.MONOSPACE);
            text.setTag(R.id.tag_original_mono, mono);
        }
        applyTypeface(text, mono, settings);
    }

    private static void applyTypeface(TextView text, boolean mono, UiSettings settings) {
        android.graphics.Typeface family;
        if (mono) {
            family = "sans".equals(settings.numericFont())
                    ? android.graphics.Typeface.SANS_SERIF
                    : android.graphics.Typeface.MONOSPACE;
        } else {
            String setting = settings.fontFamily();
            if ("serif".equals(setting)) family = android.graphics.Typeface.SERIF;
            else if ("mono".equals(setting)) family = android.graphics.Typeface.MONOSPACE;
            else family = android.graphics.Typeface.SANS_SERIF;
        }
        int style = text.getTypeface() == null ? android.graphics.Typeface.NORMAL : text.getTypeface().getStyle();
        android.graphics.Typeface typeface = android.graphics.Typeface.create(family, style);
        text.setTypeface(typeface);
        boolean bold = "bold".equals(settings.fontWeight()) && !mono;
        text.getPaint().setFakeBoldText(bold);
    }

    private static int textRole(TextView text) {
        int color = text.getCurrentTextColor();
        UiSettings.Palette d = UiSettings.GRAPHITE;
        if (color == d.text) return ROLE_TEXT;
        if (color == d.textDim) return ROLE_DIM;
        if (color == d.textFaint) return ROLE_FAINT;
        if (color == d.accent) return ROLE_ACCENT;
        if (color == d.onAccent) return ROLE_ON_ACCENT;
        if (color == d.ok) return ROLE_OK;
        if (color == d.warn) return ROLE_WARN;
        if (color == d.err) return ROLE_ERR;
        return ROLE_NONE;
    }

    private static int roleColor(int role, UiSettings.Palette p) {
        switch (role) {
            case ROLE_TEXT: return p.text;
            case ROLE_DIM: return p.textDim;
            case ROLE_FAINT: return p.textFaint;
            case ROLE_ACCENT: return p.accent;
            case ROLE_ON_ACCENT: return p.onAccent;
            case ROLE_OK: return p.ok;
            case ROLE_WARN: return p.warn;
            case ROLE_ERR: return p.err;
            default: return p.text;
        }
    }

    private static int inferBackgroundRole(View view, Drawable bg, UiSettings.Palette p) {
        int color = backgroundColor(bg);
        if (color != 0) {
            if (color == UiSettings.GRAPHITE.panel || color == p.panel) return BG_PANEL;
            if (color == UiSettings.GRAPHITE.panelHead || color == p.panelHead) return BG_HEAD;
            if (color == UiSettings.GRAPHITE.input || color == p.input) return BG_INPUT;
            if (color == UiSettings.GRAPHITE.accent || color == p.accent) {
                return view instanceof TextView && textRole((TextView) view) == ROLE_ON_ACCENT
                        ? BG_PRIMARY : BG_ACCENT;
            }
            if (color == UiSettings.GRAPHITE.accentSoft || color == p.accentSoft) return BG_ACCENT_SOFT;
            if (color == UiSettings.GRAPHITE.bg || color == p.bg) return BG_BG;
            if (color == UiSettings.GRAPHITE.chrome || color == p.chrome) return BG_CHROME;
            if (color == UiSettings.GRAPHITE.border || color == p.border) return BG_BORDER;
            if (color == 0xFF0F1620 || color == UiSettings.blend(p.panel, p.bg, 0.55f)) return BG_CHIP_OFF;
            return BG_NONE;
        }
        if (bg instanceof StateListDrawable && view instanceof TextView) {
            return textRole((TextView) view) == ROLE_ON_ACCENT ? BG_PRIMARY : BG_GHOST;
        }
        return BG_NONE;
    }

    private static int backgroundColor(Drawable drawable) {
        if (drawable instanceof ColorDrawable) {
            return ((ColorDrawable) drawable).getColor();
        }
        if (drawable instanceof GradientDrawable) {
            ColorStateList state = ((GradientDrawable) drawable).getColor();
            if (state != null) return state.getDefaultColor();
        }
        return 0;
    }

    private static Drawable replaceBackground(int role, UiSettings.Palette p, View view) {
        switch (role) {
            case BG_PANEL:
                return shape(p.panel, p.border, dp(view, 1), dp(view, 10), dp(view, 10));
            case BG_HEAD:
                return shape(p.panelHead, p.borderSoft, dp(view, 1), dp(view, 10), 0);
            case BG_INPUT:
                return shape(p.input, p.border, dp(view, 1), dp(view, 6), dp(view, 6));
            case BG_ACCENT_SOFT:
                return shape(p.accentSoft, p.accent, dp(view, 1), dp(view, 7), dp(view, 7));
            case BG_ACCENT:
                return shape(p.accent, p.accent, 0, dp(view, 7), dp(view, 7));
            case BG_PRIMARY:
                return primary(p, view);
            case BG_GHOST:
                return ghost(p, view);
            case BG_BG:
                return new ColorDrawable(p.bg);
            case BG_CHROME:
                return new ColorDrawable(p.chrome);
            case BG_BORDER:
                return new ColorDrawable(p.border);
            case BG_CHIP_OFF:
                return shape(UiSettings.blend(p.panel, p.bg, 0.55f), p.borderSoft,
                        dp(view, 1), dp(view, 6), dp(view, 6));
            default:
                return view.getBackground();
        }
    }

    private static GradientDrawable shape(int fill, int stroke, int strokeWidthPx,
                                          float topRadius, float bottomRadius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(fill);
        if (strokeWidthPx > 0) drawable.setStroke(strokeWidthPx, stroke);
        if (topRadius == bottomRadius) {
            drawable.setCornerRadius(topRadius);
        } else {
            drawable.setCornerRadii(new float[]{
                    topRadius, topRadius, topRadius, topRadius,
                    bottomRadius, bottomRadius, bottomRadius, bottomRadius});
        }
        return drawable;
    }

    private static Drawable primary(UiSettings.Palette p, View view) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                shape(p.accentSoft, p.accentSoft, 0, dp(view, 7), dp(view, 7)));
        states.addState(new int[]{android.R.attr.state_pressed},
                shape(UiSettings.blend(p.accent, 0xFF000000, 0.18f), p.accent, 0,
                        dp(view, 7), dp(view, 7)));
        states.addState(new int[]{},
                shape(p.accent, p.accent, 0, dp(view, 7), dp(view, 7)));
        return states;
    }

    private static Drawable ghost(UiSettings.Palette p, View view) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                shape(p.input, p.borderSoft, dp(view, 1), dp(view, 7), dp(view, 7)));
        states.addState(new int[]{android.R.attr.state_pressed},
                shape(p.accentSoft, p.accent, dp(view, 1), dp(view, 7), dp(view, 7)));
        states.addState(new int[]{},
                shape(p.input, p.border, dp(view, 1), dp(view, 7), dp(view, 7)));
        return states;
    }

    private static void applyDensity(Activity activity, UiSettings settings) {
        float scale = settings.densityScale();
        int pad = Math.round(activity.getResources().getDisplayMetrics().density * 5f * scale);
        for (int id : new int[]{R.id.workspace_test, R.id.workspace_ai}) {
            View view = activity.findViewById(id);
            if (view != null) view.setPadding(pad, pad, pad, pad);
        }
        View logScroll = activity.findViewById(R.id.log_scroll);
        if (logScroll != null && logScroll.getLayoutParams() != null) {
            int height = Math.max(
                    Math.round(activity.getResources().getDisplayMetrics().density * 50f * scale),
                    Math.round(dp(logScroll, 34)));
            logScroll.getLayoutParams().height = height;
            logScroll.requestLayout();
        }
    }

    private static int dp(View view, float value) {
        return Math.round(view.getResources().getDisplayMetrics().density * value);
    }
}
