package net.latonita.rebuttonmi;

import android.content.Context;
import android.content.SharedPreferences;

/** Everything Rebutton remembers, in one SharedPreferences file. */
final class Store {
    /** Layout state as last seen: unknown, applied (by us or confirmed over adb), or removed. */
    static final int STATE_UNKNOWN = 0;
    static final int STATE_APPLIED = 1;
    static final int STATE_REMOVED = 2;
    static final int STATE_OTHER = 3;

    private final SharedPreferences p;

    Store(Context c) {
        p = c.getApplicationContext().getSharedPreferences("rebutton", Context.MODE_PRIVATE);
    }

    boolean setupDone() { return p.getBoolean("setup_done", false); }
    void setSetupDone(boolean v) { p.edit().putBoolean("setup_done", v).apply(); }

    /** Chosen layout variant id, or null before the wizard picked one. */
    String layoutId() { return p.getString("layout", null); }
    void setLayoutId(String id) { p.edit().putString("layout", id).apply(); }

    Layout layout(Context c) {
        Layout l = Layout.byId(p.getString("layout", ""));
        return l != null ? l.base : Layout.guess(c);
    }

    /** Package to launch for a slot, or "" for "Do nothing". */
    String target(Slot s) { return p.getString("target_" + s.index, ""); }
    void setTarget(Slot s, String pkg) {
        p.edit().putString("target_" + s.index, pkg == null ? "" : pkg).apply();
    }

    /** Whether the press test confirmed (or the user kept) this button. */
    boolean confirmed(Slot s) { return p.getBoolean("confirmed_" + s.index, false); }
    void setConfirmed(Slot s, boolean v) { p.edit().putBoolean("confirmed_" + s.index, v).apply(); }

    /** True when the PatchWall button should be media Play/Pause (the media twin layout). */
    boolean mediaMode() { return p.getBoolean("media_mode", false); }
    void setMediaMode(boolean v) { p.edit().putBoolean("media_mode", v).apply(); }

    int layoutState() { return p.getInt("layout_state", STATE_UNKNOWN); }
    long layoutStateTime() { return p.getLong("layout_state_time", 0); }
    /** Layout id the state refers to (for STATE_APPLIED), or null. */
    String layoutStateId() { return p.getString("layout_state_id", null); }
    void setLayoutState(int state, String layoutId) {
        p.edit().putInt("layout_state", state).putString("layout_state_id", layoutId)
            .putLong("layout_state_time", System.currentTimeMillis()).apply();
    }
}
