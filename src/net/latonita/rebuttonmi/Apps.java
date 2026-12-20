package net.latonita.rebuttonmi;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Installed-app helpers, the conflict check and the app picker dialog. */
final class Apps {
    private Apps() { }

    static Intent launchIntent(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        Intent it = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (it == null) it = pm.getLaunchIntentForPackage(pkg);
        return it;
    }

    static String appLabel(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return c.getString(R.string.do_nothing);
        try {
            PackageManager pm = c.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return pm.getApplicationLabel(ai).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return c.getString(R.string.app_not_installed, pkg);
        }
    }

    /**
     * Other apps that also resolve this slot's launch intent. If there are any, the system
     * shows a chooser (or opens the other app) instead of going straight to Rebutton.
     */
    static List<String> conflicts(Context c, Slot s) {
        PackageManager pm = c.getPackageManager();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(s.category);
        List<String> out = new ArrayList<>();
        for (ResolveInfo ri : pm.queryIntentActivities(q, PackageManager.MATCH_DEFAULT_ONLY)) {
            if (ri.activityInfo == null || c.getPackageName().equals(ri.activityInfo.packageName)) continue;
            String label = ri.loadLabel(pm).toString();
            if (!out.contains(label)) out.add(label);
        }
        return out;
    }

    /** One picker entry; pkg "" means "do nothing". */
    static final class App implements Comparable<App> {
        final String pkg;
        final String label;
        final Drawable icon;
        App(String pkg, String label, Drawable icon) { this.pkg = pkg; this.label = label; this.icon = icon; }
        @Override public int compareTo(App o) { return label.compareToIgnoreCase(o.label); }
    }

    static List<App> launchable(Context c) {
        PackageManager pm = c.getPackageManager();
        Set<String> seen = new HashSet<>();
        List<App> apps = new ArrayList<>();
        String[] cats = {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER};
        for (String cat : cats) {
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(cat);
            for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(c.getPackageName()) || !seen.add(pkg)) continue;
                apps.add(new App(pkg, ri.loadLabel(pm).toString(), ri.loadIcon(pm)));
            }
        }
        Collections.sort(apps);
        return apps;
    }

    interface Picked {
        void onPicked(String pkg);
    }

    /** Picker value meaning "PatchWall button = media Play/Pause" (the media twin layout). */
    static final String MEDIA = "@media";

    /** App picker: "Do nothing" plus every launchable app. */
    static void pick(Activity a, String title, String current, Picked cb) {
        pick(a, title, current, false, true, cb);
    }

    /**
     * List dialog with icons; the current choice is ticked and pre-selected.
     * {@code media} adds a "Play / Pause (media)" entry (value {@link #MEDIA}) right after
     * "Do nothing".
     * Without {@code apps} the only other entry is "Xiaomi default" (value "").
     */
    static void pick(final Activity a, String title, final String current, boolean media, boolean apps,
                     final Picked cb) {
        // Order: "Do nothing" / "Xiaomi default", then "Play / Pause", then the apps.
        final List<App> items = new ArrayList<>();
        items.add(new App("", a.getString(apps ? R.string.do_nothing : R.string.xiaomi_default), null));
        if (media) items.add(new App(MEDIA, a.getString(R.string.media_play_pause), null));
        if (apps) items.addAll(launchable(a));

        int checked = 0;
        for (int i = 0; i < items.size(); i++) if (items.get(i).pkg.equals(current)) checked = i;

        ArrayAdapter<App> adapter = new ArrayAdapter<App>(a, 0, items) {
            @Override
            public View getView(int pos, View convert, ViewGroup parent) {
                LinearLayout row;
                ImageView iv;
                TextView tv;
                if (convert == null) {
                    row = new LinearLayout(a);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(Ui.dp(a, 20), Ui.dp(a, 10), Ui.dp(a, 20), Ui.dp(a, 10));
                    iv = new ImageView(a);
                    row.addView(iv, new LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 40)));
                    tv = new TextView(a);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
                    tv.setPadding(Ui.dp(a, 16), 0, 0, 0);
                    row.addView(tv);
                } else {
                    row = (LinearLayout) convert;
                    iv = (ImageView) row.getChildAt(0);
                    tv = (TextView) row.getChildAt(1);
                }
                App app = getItem(pos);
                iv.setImageDrawable(app.icon);
                iv.setVisibility(app.icon == null ? View.INVISIBLE : View.VISIBLE);
                tv.setText((app.pkg.equals(current) ? "\u2713  " : "") + app.label);
                return row;
            }
        };

        AlertDialog d = new AlertDialog.Builder(a)
            .setTitle(title)
            .setAdapter(adapter, (dialog, which) -> cb.onPicked(items.get(which).pkg))
            .create();
        d.show();
        final int sel = checked;
        // Leave about one row above the selection visible, so the list context stays clear.
        d.getListView().post(() -> d.getListView().setSelectionFromTop(sel, sel > 0 ? Ui.dp(a, 64) : 0));
    }
}
