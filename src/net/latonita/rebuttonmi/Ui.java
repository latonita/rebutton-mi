package net.latonita.rebuttonmi;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small view factory: TV-sized text and buttons with a strong D-pad focus highlight. */
final class Ui {
    private Ui() { }

    static final int FOCUS_BLUE = 0xFF1E88E5;
    static final int ROW_GREY = 0xFF3A3A3A;
    static final int OK_GREEN = 0xFF66BB6A;
    static final int WARN_AMBER = 0xFFFFB74D;
    static final int ERR_RED = 0xFFEF5350;

    static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context c, CharSequence s, int sp, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(0xFFFFFFFF);
        t.setLineSpacing(0, 1.15f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView title(Context c, CharSequence s) {
        TextView t = text(c, s, 28, true);
        t.setPadding(0, 0, 0, dp(c, 8));
        return t;
    }

    static TextView body(Context c, CharSequence s) {
        TextView t = text(c, s, 17, false);
        t.setTextColor(0xFFE0E0E0);
        t.setPadding(0, 0, 0, dp(c, 12));
        return t;
    }

    static TextView mono(Context c, CharSequence s) {
        TextView t = text(c, s, 14, false);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(false);
        t.setBackgroundColor(0xFF202020);
        t.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        return t;
    }

    /** Full-width list row. */
    static Button row(Context c, CharSequence s) {
        Button b = button(c, s, 19);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setPadding(dp(c, 22), dp(c, 12), dp(c, 22), dp(c, 12));
        return b;
    }

    /** Compact action button for a button bar. */
    static Button action(Context c, CharSequence s) {
        Button b = button(c, s, 17);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 22), dp(c, 8), dp(c, 22), dp(c, 8));
        b.setMinWidth(dp(c, 120));
        return b;
    }

    private static Button button(Context c, CharSequence s, int sp) {
        Button b = new Button(c);
        b.setAllCaps(false);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(focusBackground(c));
        b.setStateListAnimator(null);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setFocusable(true);
        return b;
    }

    /** Bright blue with a white border when focused, dim grey otherwise, faded when disabled. */
    static StateListDrawable focusBackground(Context c) {
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(FOCUS_BLUE);
        focused.setCornerRadius(dp(c, 8));
        focused.setStroke(dp(c, 3), 0xFFFFFFFF);
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(ROW_GREY);
        normal.setCornerRadius(dp(c, 8));
        GradientDrawable disabled = new GradientDrawable();
        disabled.setColor(0xFF262626);
        disabled.setCornerRadius(dp(c, 8));
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{-android.R.attr.state_enabled}, disabled);
        s.addState(new int[]{android.R.attr.state_focused}, focused);
        s.addState(new int[]{}, normal);
        return s;
    }

    static LinearLayout.LayoutParams rowParams(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 8);
        return lp;
    }

    static LinearLayout.LayoutParams actionParams(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(c, 12);
        return lp;
    }

    static LinearLayout hbar(Context c) {
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, dp(c, 8), 0, 0);
        return bar;
    }

    static LinearLayout vbox(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }
}
