package net.latonita.rebuttonmi;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Publishes res/xml/keyboard_layouts.xml to InputManager; never does anything itself. */
public class KeyboardLayoutsReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) { }
}
