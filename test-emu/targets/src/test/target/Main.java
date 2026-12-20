package test.target;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.TextView;

/** Stub launch target for the emulator test bench: shows its package name and logs each start. */
public class Main extends Activity {
    private TextView text;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        text = new TextView(this);
        text.setTextSize(48);
        text.setTextColor(Color.WHITE);
        text.setBackgroundColor(0xFF203040);
        text.setGravity(Gravity.CENTER);
        setContentView(text);
        show(getIntent(), "onCreate");
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        show(i, "onNewIntent");
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        Log.i("TestTarget", getPackageName() + " key " + KeyEvent.keyCodeToString(e.getKeyCode())
                + " (" + e.getKeyCode() + ") scan " + e.getScanCode()
                + (e.getAction() == KeyEvent.ACTION_DOWN ? " DOWN" : " UP") + " dev " + e.getDeviceId());
        return super.dispatchKeyEvent(e);
    }

    private void show(Intent i, String how) {
        CharSequence label = getApplicationInfo().loadLabel(getPackageManager());
        text.setText(label + "\n" + getPackageName());
        Log.i("TestTarget", "started " + getPackageName() + " via " + how + " " + i);
    }
}
