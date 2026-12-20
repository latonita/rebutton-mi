package net.latonita.rebuttonmi;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Two-pane TV page: explanatory text on the left, focusable actions on the right.
 * Both panes scroll, so long text never gets clipped at 1080p.
 */
final class Page {
    final LinearLayout left;
    final LinearLayout right;
    final View root;

    Page(Activity a, CharSequence header) {
        LinearLayout outer = Ui.vbox(a);
        outer.setBackgroundColor(0xFF121418);
        outer.setPadding(Ui.dp(a, 56), Ui.dp(a, 28), Ui.dp(a, 56), Ui.dp(a, 24));

        TextView h = Ui.text(a, header == null ? "" : header, 14, false);
        h.setTextColor(0xFF90CAF9);
        h.setPadding(0, 0, 0, Ui.dp(a, 10));
        if (header == null) h.setVisibility(View.GONE);
        outer.addView(h);

        LinearLayout cols = new LinearLayout(a);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        outer.addView(cols, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        left = Ui.vbox(a);
        ScrollView ls = new ScrollView(a);
        ls.setFocusable(false);
        ls.addView(left);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.05f);
        lp.rightMargin = Ui.dp(a, 40);
        cols.addView(ls, lp);

        right = Ui.vbox(a);
        right.setGravity(Gravity.TOP);
        ScrollView rs = new ScrollView(a);
        rs.setFocusable(false);
        rs.setClipToPadding(false);
        rs.setPadding(Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4));
        rs.addView(right);
        cols.addView(rs, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        root = outer;
    }
}
