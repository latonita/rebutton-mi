package net.latonita.rebuttonmi;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import net.latonita.rebuttonmi.adb.SelfSetup;

/**
 * First-run wizard: welcome, layout variant, install the layout over adb, press test,
 * assign apps, done. One step per screen; Back goes to the previous step.
 */
public class SetupActivity extends Activity {
    private static final int WELCOME = 0, LAYOUT = 1, CONNECT = 2, TEST = 3, ASSIGN = 4, DONE = 5;
    private static final int STEPS = 6;
    private static final int TEST_SECONDS = 15;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Store store;
    private int step = WELCOME;
    private Layout layout;

    // Connect step
    // The in-flight flag lives in AdbOps (static), so it survives activity recreation.
    private boolean connectOk;
    /** Layout the running (or last) Connect applies; results for another layout are ignored. */
    private String connectTargetId;
    private boolean pcShown;
    private CharSequence connectStatus;
    private int connectColor = 0xFFBDBDBD;

    // Press-test step
    private enum Outcome { WAITING, OK, TIMEOUT }
    private final List<Slot> testSlots = new ArrayList<>();
    private int testIdx;
    private int remaining;
    private Outcome outcome = Outcome.WAITING;
    private String testNote;
    private TextView countdownView;
    private TextView noteView;

    // Assign step: keep focus on the row that was just edited
    private int assignFocus;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (step != TEST || outcome != Outcome.WAITING) return;
            remaining--;
            if (remaining <= 0) {
                LaunchKeyActivity.testListener = null;
                outcome = Outcome.TIMEOUT;
                render();
            } else {
                if (countdownView != null) countdownView.setText(getString(R.string.test_waiting, remaining));
                handler.postDelayed(this, 1000);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        layout = store.layout(this);
        connectStatus = getString(R.string.state_idle);
        if (savedInstanceState != null) {
            restore(savedInstanceState);
        } else {
            render();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("step", step);
        out.putString("layout", layout.id);
        out.putInt("testIdx", testIdx);
        out.putBoolean("connectOk", connectOk);
        out.putBoolean("pcShown", pcShown);
        out.putString("connectTarget", connectTargetId);
    }

    private void restore(Bundle in) {
        Layout l = Layout.byId(in.getString("layout"));
        if (l != null) layout = l.base;
        pcShown = in.getBoolean("pcShown");
        connectTargetId = in.getString("connectTarget");
        int savedStep = in.getInt("step", WELCOME);
        int savedIdx = in.getInt("testIdx", 0);
        boolean savedOk = in.getBoolean("connectOk");
        testSlots.clear();
        for (Slot s : Slot.ALL) if (layout.uses(s)) testSlots.add(s);
        if (savedStep == TEST) {
            go(TEST, savedIdx);
            return;
        }
        step = savedStep;
        testIdx = Math.min(savedIdx, Math.max(0, testSlots.size() - 1));
        if (step == CONNECT) {
            connectOk = savedOk;
            enterConnect();
        }
        render();
    }

    /** Connect step setup: key fingerprint, and re-attaching to a Connect still running. */
    private void enterConnect() {
        if (AdbOps.fingerprint() == null) {
            AdbOps.prepareKey(this, () -> {
                if (step == CONNECT && !isDestroyed()) render();
            });
        }
        if (AdbOps.busy()) {
            AdbOps.attach(connectCallback);
            connectCallback.onState(AdbOps.state());
        }
    }

    @Override
    protected void onDestroy() {
        LaunchKeyActivity.testListener = null;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (step == WELCOME) {
            if (store.setupDone()) startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        if (step == ASSIGN && !testSlots.isEmpty()) {
            // Return to the last tested button rather than re-testing everything.
            go(TEST, testSlots.size() - 1);
            return;
        }
        go(step - 1, 0);
    }

    private void go(int newStep, int testStart) {
        LaunchKeyActivity.testListener = null;
        handler.removeCallbacks(tick);
        if (step == CONNECT && newStep != CONNECT && AdbOps.busy()) {
            // Leaving Connect (e.g. Back to change the layout) aborts the running job.
            AdbOps.cancel();
        }
        step = newStep;
        if (step == CONNECT) {
            connectOk = false;
            connectStatus = getString(R.string.state_idle);
            connectColor = 0xFFBDBDBD;
            enterConnect();
        }
        if (step == TEST) {
            testSlots.clear();
            for (Slot s : Slot.ALL) if (layout.uses(s)) testSlots.add(s);
            testIdx = Math.min(testStart, testSlots.size() - 1);
            startTest();
            return;
        }
        if (step == ASSIGN) assignFocus = 0;
        render();
    }

    // ------------------------------------------------------------------ rendering

    private void render() {
        countdownView = null;
        noteView = null;
        Page p = new Page(this, getString(R.string.step_of, step + 1, STEPS));
        View focus;
        switch (step) {
            case WELCOME: focus = renderWelcome(p); break;
            case LAYOUT: focus = renderLayout(p); break;
            case CONNECT: focus = renderConnect(p); break;
            case TEST: focus = renderTest(p); break;
            case ASSIGN: focus = renderAssign(p); break;
            default: focus = renderDone(p); break;
        }
        setContentView(p.root);
        if (focus != null) focus.requestFocus();
    }

    private View renderWelcome(Page p) {
        p.left.addView(Ui.title(this, getString(R.string.welcome_title)));
        p.left.addView(Ui.body(this, getString(R.string.welcome_body)));
        Button start = Ui.row(this, getString(R.string.welcome_start));
        start.setOnClickListener(v -> go(LAYOUT, 0));
        p.right.addView(start, Ui.rowParams(this));
        return start;
    }

    private View renderLayout(Page p) {
        p.left.addView(Ui.title(this, getString(R.string.layout_title)));
        p.left.addView(Ui.body(this, getString(R.string.layout_body)));
        String type = Layout.remoteType(this);
        TextView hint = Ui.body(this, getString(R.string.layout_suggested,
            type == null || type.isEmpty() ? getString(R.string.remote_unknown) : type));
        hint.setTextColor(0xFF90CAF9);
        p.left.addView(hint);

        View focus = null;
        for (final Layout l : Layout.VARIANTS) {
            SpannableStringBuilder sb = new SpannableStringBuilder();
            sb.append(l == layout ? "\u2713  " : "").append(getString(l.nameRes)).append('\n');
            int start = sb.length();
            sb.append(getString(l.descRes));
            sb.setSpan(new RelativeSizeSpan(0.75f), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(0xFFDDDDDD), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            Button b = Ui.row(this, sb);
            b.setOnClickListener(v -> {
                layout = l;
                store.setLayoutId(l.id);
                go(CONNECT, 0);
            });
            p.right.addView(b, Ui.rowParams(this));
            if (l == layout) focus = b;
        }
        return focus;
    }

    private View renderConnect(Page p) {
        p.left.addView(Ui.title(this, getString(R.string.connect_title)));
        p.left.addView(Ui.body(this, getString(R.string.connect_body)));

        Button settings = Ui.row(this, getString(R.string.open_settings));
        settings.setOnClickListener(v -> openSettings(this, false));
        p.right.addView(settings, Ui.rowParams(this));

        Button connect = Ui.row(this, getString(R.string.connect) + "  (" + getString(layout.nameRes) + ")");
        final boolean busy = AdbOps.busy();
        connect.setEnabled(!busy);
        connect.setOnClickListener(v -> connect());
        p.right.addView(connect, Ui.rowParams(this));

        TextView status = Ui.body(this, connectStatus);
        status.setTextColor(connectColor);
        status.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), 0, Ui.dp(this, 8));
        p.right.addView(status);

        String fp = AdbOps.fingerprint();
        TextView fpView = Ui.body(this, fp == null ? getString(R.string.fingerprint_pending)
            : getString(R.string.fingerprint, fp));
        fpView.setTextColor(0xFF90CAF9);
        fpView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
        fpView.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 8));
        p.right.addView(fpView);

        Button cancel = null;
        if (busy) {
            cancel = Ui.row(this, getString(R.string.cancel));
            cancel.setOnClickListener(v -> AdbOps.cancel());   // closes the socket; adbd sends nothing on deny
            p.right.addView(cancel, Ui.rowParams(this));
        }

        boolean previouslyApplied = store.layoutState() == Store.STATE_APPLIED
            && layout.id.equals(store.layoutStateId());
        Button cont = null;
        if (connectOk || previouslyApplied) {
            cont = Ui.row(this, getString(R.string.connect_continue));
            cont.setOnClickListener(v -> go(TEST, 0));
            p.right.addView(cont, Ui.rowParams(this));
        }

        Button pc = Ui.row(this, getString(pcShown ? R.string.pc_toggle_hide : R.string.pc_toggle_show));
        pc.setOnClickListener(v -> {
            pcShown = !pcShown;
            render();
            View again = findViewWithTagCompat("pc");
            if (again != null) again.requestFocus();
        });
        pc.setTag("pc");
        p.right.addView(pc, Ui.rowParams(this));
        if (pcShown) {
            p.right.addView(Ui.body(this, getString(R.string.pc_body)));
            TextView cmd = Ui.mono(this, AdbOps.pcApply(this, layout));
            LinearLayout.LayoutParams lp = Ui.rowParams(this);
            lp.bottomMargin = Ui.dp(this, 12);
            p.right.addView(cmd, lp);
            Button ran = Ui.row(this, getString(R.string.pc_continue));
            ran.setOnClickListener(v -> {
                PatchWall.applied(store, layout);
                go(TEST, 0);
            });
            p.right.addView(ran, Ui.rowParams(this));
        }

        if (connectOk && cont != null) return cont;
        return busy ? cancel : connect;
    }

    private View findViewWithTagCompat(String tag) {
        View root = getWindow().getDecorView();
        return root.findViewWithTag(tag);
    }

    private void connect() {
        if (AdbOps.busy()) return;
        connectOk = false;
        connectTargetId = layout.id;
        setConnectStatus(getString(R.string.state_connecting), 0xFFBDBDBD);
        AdbOps.apply(this, layout, connectCallback);
        render();
    }

    private final AdbOps.Callback connectCallback = new AdbOps.Callback() {
        @Override public void onState(SelfSetup.State state) {
            switch (state) {
                case CONNECTING: setConnectStatus(getString(R.string.state_connecting), 0xFFBDBDBD); break;
                case WAITING_FOR_ALLOW: setConnectStatus(getString(R.string.state_waiting), Ui.WARN_AMBER); break;
                case RUNNING: setConnectStatus(getString(R.string.state_running), 0xFFBDBDBD); break;
                default: return; // DONE / ERROR are handled with the result
            }
            if (step == CONNECT && !isDestroyed()) render();
        }

        @Override public void onResult(AdbOps.Outcome r) {
            Layout target = Layout.byId(connectTargetId);
            if (r.success && target != null) {
                // The remote now has this layout, whatever the wizard shows.
                PatchWall.applied(store, target);
            }
            if (isDestroyed() || step != CONNECT) return;
            if (r.success && target == layout) {
                connectOk = true;
                setConnectStatus(getString(R.string.state_done), Ui.OK_GREEN);
            } else if (r.success || r.cancelled) {
                setConnectStatus(getString(R.string.state_idle), 0xFFBDBDBD);
            } else {
                setConnectStatus(getString(R.string.state_error, AdbOps.describe(SetupActivity.this, r)), Ui.ERR_RED);
            }
            render();
        }
    };

    private void setConnectStatus(CharSequence s, int color) {
        connectStatus = s;
        connectColor = color;
    }

    // ------------------------------------------------------------------ press test

    private void startTest() {
        handler.removeCallbacks(tick);
        outcome = Outcome.WAITING;
        testNote = null;
        remaining = TEST_SECONDS;
        LaunchKeyActivity.testListener = this::onPress;
        render();
        handler.postDelayed(tick, 1000);
    }

    private void onPress(Slot pressed) {
        if (step != TEST || isDestroyed()) return;
        Slot want = testSlots.get(testIdx);
        if (pressed == want) {
            if (outcome == Outcome.OK) return;
            outcome = Outcome.OK;
            handler.removeCallbacks(tick);
            LaunchKeyActivity.testListener = null;
            store.setConfirmed(want, true);
            store.setLayoutState(Store.STATE_APPLIED, layout.id);
            render();
            handler.postDelayed(this::nextTest, 1200);
        } else if (outcome == Outcome.WAITING) {
            testNote = getString(R.string.test_wrong, layout.buttonLabel(this, pressed), layout.buttonLabel(this, want));
            if (noteView != null) {
                noteView.setText(testNote);
                noteView.setVisibility(View.VISIBLE);
            }
        }
    }

    private void nextTest() {
        if (step != TEST) return;
        testIdx++;
        if (testIdx < testSlots.size()) startTest();
        else go(ASSIGN, 0);
    }

    private View renderTest(Page p) {
        Slot s = testSlots.get(testIdx);
        String label = layout.buttonLabel(this, s);
        p.left.addView(Ui.title(this, getString(R.string.test_title)));
        TextView prog = Ui.body(this, getString(R.string.test_progress, testIdx + 1, testSlots.size()));
        prog.setTextColor(0xFF90CAF9);
        p.left.addView(prog);
        TextView prompt = Ui.text(this, getString(R.string.test_press, label), 26, true);
        prompt.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 12));
        p.left.addView(prompt);

        TextView status;
        switch (outcome) {
            case OK:
                status = Ui.text(this, getString(R.string.test_ok), 22, true);
                status.setTextColor(Ui.OK_GREEN);
                break;
            case TIMEOUT:
                status = Ui.body(this, getString(R.string.test_timeout));
                status.setTextColor(Ui.WARN_AMBER);
                break;
            default:
                status = Ui.text(this, getString(R.string.test_waiting, remaining), 20, false);
                status.setTextColor(0xFFBDBDBD);
                countdownView = status;
        }
        p.left.addView(status);

        noteView = Ui.body(this, testNote == null ? "" : testNote);
        noteView.setTextColor(Ui.WARN_AMBER);
        noteView.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        noteView.setVisibility(testNote == null ? View.GONE : View.VISIBLE);
        p.left.addView(noteView);

        List<String> others = Apps.conflicts(this, s);
        if (!others.isEmpty()) {
            TextView c = Ui.body(this, getString(R.string.conflict_explain, label, join(others)));
            c.setTextColor(Ui.WARN_AMBER);
            p.left.addView(c);
        }

        View focus = null;
        if (outcome == Outcome.TIMEOUT) {
            Button retry = Ui.row(this, getString(R.string.test_retry));
            retry.setOnClickListener(v -> startTest());
            p.right.addView(retry, Ui.rowParams(this));
            focus = retry;
        }
        Button skip = Ui.row(this, getString(R.string.test_skip));
        skip.setOnClickListener(v -> {
            store.setConfirmed(s, true);
            stopWaiting();
            nextTest();
        });
        Button missing = Ui.row(this, getString(R.string.test_missing));
        missing.setOnClickListener(v -> {
            store.setConfirmed(s, false);
            stopWaiting();
            nextTest();
        });
        p.right.addView(missing, Ui.rowParams(this));
        p.right.addView(skip, Ui.rowParams(this));
        if (outcome == Outcome.OK) {
            skip.setEnabled(false);
            missing.setEnabled(false);
        }
        return focus != null ? focus : missing;
    }

    private void stopWaiting() {
        handler.removeCallbacks(tick);
        LaunchKeyActivity.testListener = null;
    }

    // ------------------------------------------------------------------ assign + done

    private View renderAssign(Page p) {
        p.left.addView(Ui.title(this, getString(R.string.assign_title)));
        List<Slot> slots = new ArrayList<>();
        for (Slot s : Slot.ALL) if (layout.uses(s) && store.confirmed(s)) slots.add(s);

        if (slots.isEmpty()) {
            TextView t = Ui.text(this, getString(R.string.test_none_title), 20, true);
            t.setTextColor(Ui.WARN_AMBER);
            p.left.addView(t);
            p.left.addView(Ui.body(this, getString(R.string.test_none_body)));
        } else {
            p.left.addView(Ui.body(this, getString(R.string.assign_body)));
        }

        View focus = null;
        for (int i = 0; i < slots.size(); i++) {
            final Slot s = slots.get(i);
            final int idx = i;
            final String label = layout.buttonLabel(this, s);
            List<String> others = Apps.conflicts(this, s);
            String text = getString(R.string.row_value, label, Apps.appLabel(this, store.target(s)));
            if (!others.isEmpty()) {
                text = getString(R.string.conflict_short, text);
                TextView c = Ui.body(this, getString(R.string.conflict_explain, label, join(others)));
                c.setTextColor(Ui.WARN_AMBER);
                p.left.addView(c);
            }
            Button b;
            if (s == layout.patchSlot) {
                b = Ui.row(this, getString(R.string.row_value, label, PatchWall.value(this, store, layout)));
                b.setOnClickListener(v -> PatchWall.pick(this, layout, () -> {
                    assignFocus = idx;
                    if (step == ASSIGN && !isDestroyed()) render();
                }));
            } else {
                b = Ui.row(this, text);
                b.setOnClickListener(v -> Apps.pick(this, label, store.target(s), pkg -> {
                    store.setTarget(s, pkg);
                    assignFocus = idx;
                    render();
                }));
            }
            p.right.addView(b, Ui.rowParams(this));
            if (i == assignFocus) focus = b;
        }
        if (layout.patchSlot == null) {
            // No launch slot for PatchWall in this variant; it can still become Play/Pause.
            final int idx = slots.size();
            Button b = Ui.row(this, getString(R.string.row_value, PatchWall.label(this),
                PatchWall.value(this, store, layout)));
            b.setOnClickListener(v -> PatchWall.pick(this, layout, () -> {
                assignFocus = idx;
                if (step == ASSIGN && !isDestroyed()) render();
            }));
            p.right.addView(b, Ui.rowParams(this));
            if (idx == assignFocus) focus = b;
        }
        p.left.addView(Ui.body(this, getString(R.string.media_note)));
        Button next = Ui.row(this, getString(R.string.next));
        next.setOnClickListener(v -> go(DONE, 0));
        p.right.addView(next, Ui.rowParams(this));
        return focus != null ? focus : next;
    }

    private View renderDone(Page p) {
        p.left.addView(Ui.title(this, getString(R.string.done_title)));
        p.left.addView(Ui.body(this, getString(R.string.done_body)));
        Button finish = Ui.row(this, getString(R.string.finish));
        finish.setOnClickListener(v -> {
            store.setSetupDone(true);
            startActivity(new Intent(this, MainActivity.class));
            finish();
        });
        Button dev = Ui.row(this, getString(R.string.open_dev_settings));
        dev.setOnClickListener(v -> openSettings(this, true));
        p.right.addView(finish, Ui.rowParams(this));
        p.right.addView(dev, Ui.rowParams(this));
        return finish;
    }

    // ------------------------------------------------------------------ helpers

    /** Developer options if they resolve, else About (device info), else the Settings home. */
    static void openSettings(Context c, boolean developerOnly) {
        String[] actions = developerOnly
            ? new String[]{Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, Settings.ACTION_SETTINGS}
            : new String[]{Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, Settings.ACTION_DEVICE_INFO_SETTINGS,
                Settings.ACTION_SETTINGS};
        PackageManager pm = c.getPackageManager();
        for (String a : actions) {
            Intent it = new Intent(a);
            if (it.resolveActivity(pm) == null) continue;
            try {
                c.startActivity(it);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // try the next one
            }
        }
    }

    static String join(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (String s : items) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(s);
        }
        return sb.toString();
    }
}
