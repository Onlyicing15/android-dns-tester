package com.onlyicing.dnsconsole.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Programmatic view helpers for the manager, model browser and settings dialogs. */
public final class Widgets {

    private Widgets() {}

    public static int dp(Context context, float value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    public static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    public static LinearLayout row(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    public static TextView text(Context context, String value, float sp, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        return view;
    }

    public static TextView heading(Context context, String value, int color) {
        TextView view = text(context, value, 12f, color);
        view.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        view.setLetterSpacing(0.1f);
        return view;
    }

    public static TextView action(Context context, String value, int color) {
        TextView view = text(context, value, 11f, color);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(context, 10), dp(context, 6), dp(context, 10), dp(context, 6));
        view.setMinHeight(dp(context, 32));
        view.setBackgroundResource(com.onlyicing.dnsconsole.R.drawable.bg_button_ghost);
        return view;
    }

    public static TextView chip(Context context, String value, boolean on, int accent, int dim) {
        TextView view = text(context, value, 10.5f, on ? accent : dim);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(context, 9), dp(context, 5), dp(context, 9), dp(context, 5));
        view.setBackgroundResource(on
                ? com.onlyicing.dnsconsole.R.drawable.bg_chip_on
                : com.onlyicing.dnsconsole.R.drawable.bg_chip_off);
        return view;
    }

    public static EditText field(Context context, String hint, int textColor, int hintColor) {
        EditText input = new EditText(context);
        input.setHint(hint);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        input.setTextColor(textColor);
        input.setHintTextColor(hintColor);
        input.setBackgroundResource(com.onlyicing.dnsconsole.R.drawable.bg_input);
        input.setPadding(dp(context, 8), dp(context, 6), dp(context, 8), dp(context, 6));
        input.setSingleLine(true);
        return input;
    }

    public static void margins(View view, int left, int top, int right, int bottom) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams margin = (ViewGroup.MarginLayoutParams) params;
        margin.setMargins(left, top, right, bottom);
        view.setLayoutParams(margin);
    }

    public static void weight(View view, float weight) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) params).weight = weight;
            view.setLayoutParams(params);
        }
    }
}
