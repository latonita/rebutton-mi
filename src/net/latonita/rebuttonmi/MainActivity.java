package net.latonita.rebuttonmi;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Date;
import java.util.List;

import net.latonita.rebuttonmi.adb.SelfSetup;

/** Settings: choose the app for each confirmed button; status, setup and removal. */
public class MainActivity extends Activity {
    private Store store;
    private boolean showAll;
    /** Transient progress / result text replacing the stored status line. */
    private CharSequence statusOverride;
    private int statusColor = 0xFFBDBDBD;
    /** Tag of the view to focus after the next render. */
    private String focusTag;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        if (!store.setupDone()) {
            startActivity(new Intent(this, SetupActivity.class));
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!isFinishing()) render();
    }

    private void render() {
        Layout layout = store.layout(this);
        Page p = new Page(this, null);

        p.left.addView(Ui.title(this, getString(R.string.app_name)));
        p.left.addView(Ui.body(this, getString(R.string.settings_subtitle)));

        TextView status = Ui.body(this, statusOverride != null ? statusOverride : statusLine(layout));
        status.setTextColor(statusOverride != null ? statusColor : 0xFFBDBDBD);
        p.left.addView(status);

        View first = null;
        boolean any = false;
        for (final Slot s : Slot.ALL) {
            if (!layout.uses(s)) continue;
            boolean confirmed = store.confirmed(s);
            if (!confirmed && !showAll) continue;
            any = true;
            final String label = layout.buttonLabel(this, s);
            String text = getString(R.string.row_value, label, Apps.appLabel(this, store.target(s)));
            if (!confirmed) text = getString(R.string.not_confirmed, text);
            List<String> others = Apps.conflicts(this, s);
            if (!others.isEmpty()) {
                text = getString(R.string.conflict_short, text);
                TextView c = Ui.body(this, getString(R.string.conflict_explain, label, SetupActivity.join(others)));
                c.setTextColor(Ui.WARN_AMBER);
                p.left.addView(c);
            }
            Button b = Ui.row(this, text);
            b.setTag("slot" + s.index);
            if (s == layout.patchSlot) {
                String pt = getString(R.string.row_value, label, PatchWall.value(this, store, layout));
                b.setText(confirmed ? pt : getString(R.string.not_confirmed, pt));
                b.setOnClickListener(v -> PatchWall.pick(this, layout, () -> {
                    focusTag = "slot" + s.index;
                    if (!isDestroyed()) render();
                }));
            } else {
                b.setOnClickListener(v -> Apps.pick(this, label, store.target(s), pkg -> {
                    store.setTarget(s, pkg);
                    focusTag = "slot" + s.index;
                    render();
                }));
            }
            p.right.addView(b, Ui.rowParams(this));
            if (first == null) first = b;
        }
        if (layout.patchSlot == null) {
            any = true;
            Button b = Ui.row(this, getString(R.string.row_value, PatchWall.label(this),
                PatchWall.value(this, store, layout)));
            b.setTag("patch");
            b.setOnClickListener(v -> PatchWall.pick(this, layout, () -> {
                focusTag = "patch";
                if (!isDestroyed()) render();
            }));
            p.right.addView(b, Ui.rowParams(this));
            if (first == null) first = b;
        }
        if (!any) {
            TextView none = Ui.body(this, getString(R.string.settings_none));
            none.setTextColor(Ui.WARN_AMBER);
            p.right.addView(none);
        }

        // Spacer between the button rows and the actions
        View gap = new View(this);
        p.right.addView(gap, new LinearLayout.LayoutParams(1, Ui.dp(this, 12)));

        addAction(p, "all", getString(showAll ? R.string.show_confirmed : R.string.show_all), v -> {
            showAll = !showAll;
            focusTag = "all";
            render();
        });
        addAction(p, "check", getString(R.string.check_status), v -> checkStatus());
        addAction(p, "setup", getString(R.string.run_setup), v -> {
            startActivity(new Intent(this, SetupActivity.class));
            finish();
        });
        addAction(p, "remove", getString(R.string.remove), v -> remove());
        if (AdbOps.busy()) {
            // Closes the socket; adbd sends nothing when Allow is denied.
            addAction(p, "cancel", getString(R.string.cancel), v -> AdbOps.cancel());
        }

        setContentView(p.root);
        if (focusTag == null && AdbOps.busy()) focusTag = "cancel";
        View f = focusTag != null ? p.root.findViewWithTag(focusTag) : null;
        if (f == null) f = first != null ? first : p.root.findViewWithTag("setup");
        if (f != null) f.requestFocus();
        focusTag = null;
    }

    private void addAction(Page p, String tag, String text, View.OnClickListener l) {
        Button b = Ui.row(this, text);
        b.setTag(tag);
        // While adb work runs (single-flight), only "Show all" and Cancel stay usable.
        b.setEnabled(!AdbOps.busy() || "all".equals(tag) || "cancel".equals(tag));
        b.setOnClickListener(l);
        p.right.addView(b, Ui.rowParams(this));
    }

    private String statusLine(Layout current) {
        long t = store.layoutStateTime();
        String when = t == 0 ? "" : DateFormat.getDateFormat(this).format(new Date(t)) + " "
            + DateFormat.getTimeFormat(this).format(new Date(t));
        switch (store.layoutState()) {
            case Store.STATE_APPLIED: {
                Layout l = Layout.byId(store.layoutStateId());
                return getString(R.string.status_applied, getString((l != null ? l : current).nameRes), when);
            }
            case Store.STATE_REMOVED: return getString(R.string.status_removed, when);
            case Store.STATE_OTHER: return getString(R.string.status_other, when);
            default: return getString(R.string.status_unknown);
        }
    }

    /** Shows {@code text} as the status line; while adb work runs, focus goes to Cancel. */
    private void setBusy(boolean b, CharSequence text, int color, String focus) {
        if (b) focus = "cancel";
        statusOverride = text;
        statusColor = color;
        focusTag = focus;
        if (!isDestroyed()) render();
    }

    /** Progress text for the shared adb states. */
    private CharSequence stateText(SelfSetup.State s, CharSequence running) {
        if (s == SelfSetup.State.RUNNING) return running;
        String fp = AdbOps.fingerprint();
        String text = getString(s == SelfSetup.State.WAITING_FOR_ALLOW ? R.string.state_waiting : R.string.state_connecting);
        return text + "\n\n" + (fp == null ? getString(R.string.fingerprint_pending) : getString(R.string.fingerprint, fp));
    }

    private void checkStatus() {
        if (AdbOps.busy()) return;
        AdbOps.list(this, new AdbOps.Callback() {
            @Override public void onState(SelfSetup.State s) {
                if (s == SelfSetup.State.DONE || s == SelfSetup.State.ERROR) return;
                setBusy(true, stateText(s, getString(R.string.status_checking)),
                    s == SelfSetup.State.WAITING_FOR_ALLOW ? Ui.WARN_AMBER : 0xFFBDBDBD, "check");
            }

            @Override public void onResult(AdbOps.Outcome r) {
                if (!r.success) {
                    setBusy(false, null, 0, "check");
                    if (r.cancelled) return;
                    showUnreachable(r, AdbOps.pcCommand("list"));
                    return;
                }
                int state = -1;
                String id = null;
                for (SelfSetup.Device d : r.devices) {
                    if (d.vendorId != Integer.parseInt(SelfSetup.XIAOMI_VENDOR_HEX, 16)
                        || d.name == null || !d.name.startsWith("Xiaomi RC")) continue;
                    String cur = d.currentLayout;
                    Layout ours = Layout.byDescriptor(MainActivity.this, cur);
                    if (ours != null) {
                        state = Store.STATE_APPLIED;
                        id = ours.id;
                        store.setMediaMode(ours.isTwin());
                        break;
                    }
                    state = cur == null ? Store.STATE_REMOVED : Store.STATE_OTHER;
                }
                if (state < 0) {
                    setBusy(false, getString(R.string.state_error, getString(R.string.err_no_remote)), Ui.ERR_RED, "check");
                    return;
                }
                store.setLayoutState(state, id);
                setBusy(false, null, 0, "check");
            }
        });
        setBusy(true, stateText(SelfSetup.State.CONNECTING, ""), 0xFFBDBDBD, "check");
    }

    private void remove() {
        if (AdbOps.busy()) return;
        AdbOps.clear(this, new AdbOps.Callback() {
            @Override public void onState(SelfSetup.State s) {
                if (s == SelfSetup.State.DONE || s == SelfSetup.State.ERROR) return;
                setBusy(true, stateText(s, getString(R.string.removing)),
                    s == SelfSetup.State.WAITING_FOR_ALLOW ? Ui.WARN_AMBER : 0xFFBDBDBD, "remove");
            }

            @Override public void onResult(AdbOps.Outcome r) {
                if (r.success) {
                    store.setLayoutState(Store.STATE_REMOVED, null);
                    store.setMediaMode(false);
                    setBusy(false, getString(R.string.remove_done), Ui.OK_GREEN, "remove");
                } else {
                    setBusy(false, null, 0, "remove");
                    if (r.cancelled) return;
                    showUnreachable(r, AdbOps.pcClear(MainActivity.this));
                }
            }
        });
        setBusy(true, stateText(SelfSetup.State.CONNECTING, ""), 0xFFBDBDBD, "remove");
    }

    private void showUnreachable(AdbOps.Outcome r, String pcCommand) {
        if (isDestroyed()) return;
        LinearLayout box = Ui.vbox(this);
        box.setPadding(Ui.dp(this, 24), Ui.dp(this, 8), Ui.dp(this, 24), 0);
        box.addView(Ui.body(this, getString(R.string.adb_unreachable_body, AdbOps.describe(this, r))));
        box.addView(Ui.mono(this, pcCommand));
        new AlertDialog.Builder(this)
            .setTitle(R.string.adb_unreachable_title)
            .setView(box)
            .setPositiveButton(R.string.ok, null)
            .show();
    }
}
