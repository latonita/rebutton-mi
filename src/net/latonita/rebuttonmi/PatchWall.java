package net.latonita.rebuttonmi;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import net.latonita.rebuttonmi.adb.SelfSetup;

/**
 * The Mi/PatchWall button: either an app slot (global variant, CONTACTS) or, through the media
 * twin layout, a real MEDIA_PLAY_PAUSE key. Switching between the two re-applies the layout
 * over adb, with the same progress texts as the wizard and the PC command as fallback.
 */
final class PatchWall {
    private PatchWall() { }

    static String label(Context c) {
        return c.getString(R.string.btn_mi);
    }

    /** Current value as shown in a row. */
    static String value(Context c, Store st, Layout base) {
        if (st.mediaMode()) return c.getString(R.string.media_play_pause);
        if (base.patchSlot != null) return Apps.appLabel(c, st.target(base.patchSlot));
        return c.getString(R.string.xiaomi_default);
    }

    /** Opens the picker for the PatchWall button and applies the matching layout if needed. */
    static void pick(final Activity a, final Layout base, final Runnable after) {
        final Store st = new Store(a);
        final Slot slot = base.patchSlot;
        String current = st.mediaMode() ? Apps.MEDIA : (slot != null ? st.target(slot) : "");
        Apps.pick(a, label(a), current, true, slot != null, pkg -> {
            boolean wantMedia = Apps.MEDIA.equals(pkg);
            if (!wantMedia && slot != null) st.setTarget(slot, pkg);
            if (wantMedia == st.mediaMode()) {
                after.run();
                return;
            }
            apply(a, wantMedia ? base.twin : base, after);
        });
    }

    /**
     * Applies {@code target} over adb in a progress dialog. On failure offers Retry, the PC
     * command with "I ran it", or Cancel. Calls {@code after} when the dialog closes.
     */
    static void apply(final Activity a, final Layout target, final Runnable after) {
        final Store st = new Store(a);
        LinearLayout box = Ui.vbox(a);
        box.setPadding(Ui.dp(a, 24), Ui.dp(a, 12), Ui.dp(a, 24), 0);
        final TextView status = Ui.body(a, a.getString(R.string.state_connecting));
        box.addView(status);
        final TextView fpView = Ui.body(a, "");
        fpView.setTextColor(0xFF90CAF9);
        box.addView(fpView);
        final Runnable showFp = () -> {
            String fp = AdbOps.fingerprint();
            fpView.setText(fp == null ? a.getString(R.string.fingerprint_pending) : a.getString(R.string.fingerprint, fp));
        };
        final TextView cmd = Ui.mono(a, AdbOps.pcApply(a, target));
        cmd.setVisibility(View.GONE);
        box.addView(cmd);

        final AlertDialog d = new AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.switch_title) + ": " + a.getString(target.nameRes))
            .setView(box)
            .setPositiveButton(R.string.retry, null)
            .setNeutralButton(R.string.pc_ran, null)
            .setNegativeButton(R.string.cancel, null)
            .setCancelable(false)
            .create();
        d.setOnDismissListener(x -> after.run());
        d.show();
        final Button retry = d.getButton(AlertDialog.BUTTON_POSITIVE);
        final Button ran = d.getButton(AlertDialog.BUTTON_NEUTRAL);
        final Button cancel = d.getButton(AlertDialog.BUTTON_NEGATIVE);
        for (Button b : new Button[]{retry, ran, cancel}) {
            b.setAllCaps(false);
            b.setBackground(Ui.focusBackground(a));
            b.setTextColor(0xFFFFFFFF);
            b.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), 0);
        }

        final Runnable[] run = new Runnable[1];
        run[0] = () -> {
            retry.setVisibility(View.GONE);
            ran.setVisibility(View.GONE);
            cmd.setVisibility(View.GONE);
            status.setTextColor(0xFFE0E0E0);
            status.setText(a.getString(R.string.state_connecting));
            fpView.setVisibility(View.VISIBLE);
            showFp.run();
            cancel.requestFocus();
            AdbOps.apply(a, target, new AdbOps.Callback() {
                @Override public void onState(SelfSetup.State s) {
                    if (!d.isShowing()) return;
                    showFp.run();
                    if (s == SelfSetup.State.WAITING_FOR_ALLOW) {
                        status.setText(a.getString(R.string.state_waiting));
                        status.setTextColor(Ui.WARN_AMBER);
                    } else if (s == SelfSetup.State.RUNNING) {
                        status.setText(a.getString(R.string.state_running));
                        status.setTextColor(0xFFE0E0E0);
                    }
                }

                @Override public void onResult(AdbOps.Outcome r) {
                    if (r.success) {
                        // Record even if the user cancelled the dialog: the layout did change.
                        applied(st, target);
                        if (d.isShowing()) d.dismiss();
                        return;
                    }
                    if (!d.isShowing() || r.cancelled) return;
                    fpView.setVisibility(View.GONE);
                    status.setText(a.getString(R.string.adb_unreachable_body, AdbOps.describe(a, r)));
                    status.setTextColor(Ui.ERR_RED);
                    cmd.setVisibility(View.VISIBLE);
                    retry.setVisibility(View.VISIBLE);
                    ran.setVisibility(View.VISIBLE);
                    retry.requestFocus();
                }
            });
        };
        retry.setOnClickListener(v -> run[0].run());
        ran.setOnClickListener(v -> {
            applied(st, target);
            d.dismiss();
        });
        cancel.setOnClickListener(v -> {
            AdbOps.cancel();   // closes the socket, e.g. while waiting for "Allow"
            d.dismiss();
        });
        run[0].run();
    }

    static void applied(Store st, Layout target) {
        st.setLayoutState(Store.STATE_APPLIED, target.id);
        st.setMediaMode(target.isTwin());
    }
}
