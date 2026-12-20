package net.latonita.rebuttonmi;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * Invisible trampoline. The keyboard-layout overlay renames a remote app button to an
 * Android app-launch key (CALCULATOR, CALENDAR, ...). PhoneWindowManager then starts
 * {@code Intent.makeMainSelectorActivity(MAIN, APP_xxx)}, which resolves to this activity.
 * We forward to the app the user chose for that slot and finish immediately.
 *
 * While the setup wizard waits for a test press, the press is reported to it instead.
 */
public class LaunchKeyActivity extends Activity {
    /** Receives test presses; set by the wizard's press-test step, on the main thread. */
    interface PressListener {
        void onPress(Slot slot);
    }

    static volatile PressListener testListener;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Slot slot = Slot.fromIntent(getIntent());
        final PressListener l = testListener;
        if (slot != null && l != null) {
            final Slot s = slot;
            new Handler(Looper.getMainLooper()).post(() -> l.onPress(s));
        } else if (slot != null) {
            String pkg = new Store(this).target(slot);
            Intent it = pkg.isEmpty() ? null : Apps.launchIntent(this, pkg);
            if (it != null) {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(it);
                } catch (RuntimeException ignored) {
                    // App vanished or refused; nothing sensible to show from a trampoline.
                }
            }
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
