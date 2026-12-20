package net.latonita.rebuttonmi;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import net.latonita.rebuttonmi.adb.AdbConnection;
import net.latonita.rebuttonmi.adb.AdbException;
import net.latonita.rebuttonmi.adb.AdbKey;
import net.latonita.rebuttonmi.adb.SelfSetup;

/**
 * Runs adb work against this device's own adb daemon (127.0.0.1:5555) on a background
 * thread and reports states and the outcome on the main thread.
 */
final class AdbOps {
    private AdbOps() { }

    static final String HOST = "127.0.0.1";
    static final int PORT = 5555;
    /** How long to wait for "Allow" on the TV; the user can also cancel earlier. */
    static final int AUTH_TIMEOUT_MS = 45_000;

    static {
        SelfSetup.setAuthTimeoutMs(AUTH_TIMEOUT_MS);
    }

    /** One adb operation; at most one runs at a time (single-flight, newest wins). */
    private static final class Running {
        /** Per-job canceller, registered before the key is loaded or generated. */
        final AdbConnection.Canceller canceller = new AdbConnection.Canceller();
        /** Where states and the result go; can be re-attached, e.g. to a recreated activity. */
        volatile Callback cb;
        volatile SelfSetup.State state = SelfSetup.State.CONNECTING;
        volatile boolean finished;
    }

    /** The job in progress, or null. Main thread only. */
    private static Running current;
    private static volatile String fingerprint;

    /** True while an operation runs. */
    static boolean busy() {
        return current != null && !current.finished;
    }

    /** Last state of the running operation (meaningful only while {@link #busy()}). */
    static SelfSetup.State state() {
        Running r = current;
        return r != null ? r.state : SelfSetup.State.DONE;
    }

    /** Aborts the operation in progress (for example while waiting for "Allow"). */
    static void cancel() {
        Running r = current;
        if (r != null) r.canceller.cancel();
    }

    /** Sends the running operation's remaining states and result to {@code cb}. */
    static void attach(Callback cb) {
        Running r = current;
        if (r != null && !r.finished) r.cb = cb;
    }

    /**
     * Fingerprint of our adb key, as the system's "Allow USB debugging?" dialog shows it,
     * or null until the key has been loaded (see {@link #prepareKey}).
     */
    static String fingerprint() {
        return fingerprint;
    }

    /** Loads or creates the key in the background so its fingerprint can be shown before connecting. */
    static void prepareKey(Context ctx, final Runnable onReady) {
        final File keyFile = new File(ctx.getApplicationContext().getFilesDir(), "adbkey");
        final Handler main = new Handler(Looper.getMainLooper());
        Thread t = new Thread(() -> {
            try {
                fingerprint = AdbKey.loadOrCreate(keyFile).getFingerprint();
            } catch (IOException | RuntimeException ignored) {
                // shown as unknown; connecting will report the error
            }
            main.post(onReady);
        }, "rebuttonmi-key");
        t.setDaemon(true);
        t.start();
    }

    /** Result of one operation. */
    static final class Outcome {
        final boolean success;
        final String message;
        /** Non-null only when the adb connection itself failed. */
        final AdbException.Kind errorKind;
        final List<SelfSetup.Device> devices;
        /** The user cancelled (or a newer operation replaced this one). */
        final boolean cancelled;

        Outcome(boolean success, String message, AdbException.Kind errorKind, List<SelfSetup.Device> devices,
                boolean cancelled) {
            this.success = success;
            this.message = message == null ? "" : message;
            this.errorKind = errorKind;
            this.devices = devices != null ? devices : new ArrayList<>();
            this.cancelled = cancelled && !success;
        }

        static Outcome of(SelfSetup.Result r, boolean cancelled) {
            if (r == null) return new Outcome(false, "?", null, null, cancelled);
            return new Outcome(r.success, r.message, r.errorKind, r.devices, cancelled);
        }
    }

    interface Callback {
        void onState(SelfSetup.State state);
        void onResult(Outcome outcome);
    }

    private interface Job {
        Outcome run(AdbKey key, File keyFile, String apk, AdbConnection.Canceller c, SelfSetup.Listener l);
    }

    private static void start(Context ctx, Callback cb, final Job job) {
        if (busy()) current.canceller.cancel();   // single-flight: the newest request wins
        final Running r = new Running();
        r.cb = cb;
        current = r;
        final Context c = ctx.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        final File keyFile = new File(c.getFilesDir(), "adbkey");
        final String apk = c.getApplicationInfo().sourceDir;
        final SelfSetup.Listener l = (state, msg) -> main.post(() -> {
            if (r.finished) return;
            r.state = state;
            Callback cur = r.cb;
            if (cur != null) cur.onState(state);
        });
        Thread t = new Thread(() -> {
            Outcome o;
            try {
                l.onState(SelfSetup.State.CONNECTING, HOST);
                AdbKey key = AdbKey.loadOrCreate(keyFile);
                fingerprint = key.getFingerprint();
                l.onState(SelfSetup.State.CONNECTING, HOST);   // re-render with the fingerprint
                if (r.canceller.isCancelled()) {
                    o = new Outcome(false, "cancelled", null, null, true);
                } else {
                    o = job.run(key, keyFile, apk, r.canceller, l);
                }
            } catch (IOException e) {
                o = new Outcome(false, e.getMessage(), AdbException.Kind.IO, null, r.canceller.isCancelled());
            } catch (RuntimeException e) {
                o = new Outcome(false, String.valueOf(e), null, null, r.canceller.isCancelled());
            }
            final Outcome fo = o;
            main.post(() -> {
                r.finished = true;
                if (current == r) current = null;
                Callback cur = r.cb;
                if (cur != null) cur.onResult(fo);
            });
        }, "rebuttonmi-adb");
        t.setDaemon(true);
        t.start();
    }

    static void apply(Context ctx, final Layout layout, Callback cb) {
        final String desc = layout.descriptor(ctx);
        start(ctx, cb, (key, keyFile, apk, c, l) -> Outcome.of(SelfSetup.runHelper(HOST, PORT, keyFile, apk, l, c,
            "setall", SelfSetup.XIAOMI_VENDOR_HEX, desc), c.isCancelled()));
    }

    static void list(Context ctx, Callback cb) {
        start(ctx, cb, (key, keyFile, apk, c, l) ->
            Outcome.of(SelfSetup.runHelper(HOST, PORT, keyFile, apk, l, c, "list"), c.isCancelled()));
    }

    /**
     * Removes every RebuttonMi layout (variants and media twins) from the remote in one adb
     * session, so the user sees at most one "Allow" prompt. Removing only the current layout
     * is not enough: another of ours still enabled on the device would become current.
     */
    static void clear(Context ctx, Callback cb) {
        final List<String> descs = new ArrayList<>();
        for (Layout l : Layout.ALL) descs.add(l.descriptor(ctx));
        start(ctx, cb, (key, keyFile, apk, canceller, l) -> {
            AdbConnection conn = null;
            try {
                conn = AdbConnection.connect(HOST, PORT, key, AUTH_TIMEOUT_MS,
                    () -> l.onState(SelfSetup.State.WAITING_FOR_ALLOW, ""), canceller);
                l.onState(SelfSetup.State.RUNNING, "clearall");
                String last = "";
                for (String d : descs) {
                    String out = conn.shell(SelfSetup.buildCommand(apk, "clearall", SelfSetup.XIAOMI_VENDOR_HEX, d));
                    String status = statusLine(out);
                    if (status == null || !status.startsWith("OK")) {
                        String msg = status == null ? out.trim() : status.substring(3).trim();
                        l.onState(SelfSetup.State.ERROR, msg);
                        return new Outcome(false, msg, null, null, false);
                    }
                    last = status.substring(2).trim();
                }
                l.onState(SelfSetup.State.DONE, last);
                return new Outcome(true, last, null, null, false);
            } catch (AdbException e) {
                l.onState(SelfSetup.State.ERROR, e.getMessage());
                return new Outcome(false, e.getMessage(), e.getKind(), null, canceller.isCancelled());
            } finally {
                if (conn != null) conn.close();
            }
        });
    }

    private static String statusLine(String out) {
        String status = null;
        for (String raw : out.split("\n")) {
            String line = raw.trim();
            if (line.equals("OK") || line.startsWith("OK ") || line.startsWith("ERR")) status = line;
        }
        return status;
    }

    /** Human-readable reason for a failed outcome. */
    static String describe(Context c, Outcome r) {
        if (r == null) return c.getString(R.string.err_generic, "?");
        if (r.errorKind != null) {
            switch (r.errorKind) {
                case CONNECTION_REFUSED: return c.getString(R.string.err_refused);
                case AUTH_TIMEOUT:
                case AUTH_REJECTED: return c.getString(R.string.err_denied);
                case TLS_REQUIRED: return c.getString(R.string.err_tls);
                case TIMEOUT: return c.getString(R.string.err_timeout);
                default: return c.getString(R.string.err_generic, r.message);
            }
        }
        if (r.message.startsWith("no input device")) return c.getString(R.string.err_no_remote);
        return c.getString(R.string.err_generic, r.message);
    }

    private static final String SHELL_PREFIX = "CLASSPATH=$(pm path net.latonita.rebuttonmi | cut -d: -f2) "
        + "app_process /system/bin " + SelfSetup.SHELL_MAIN_CLASS;

    /** Command to run inside {@code adb shell} on a PC; does the same as the buttons. */
    static String pcCommand(String... args) {
        StringBuilder sb = new StringBuilder("adb shell\n").append(SHELL_PREFIX);
        for (String a : args) sb.append(' ').append(a);
        return sb.toString();
    }

    static String pcApply(Context c, Layout l) {
        return pcCommand("setall", SelfSetup.XIAOMI_VENDOR_HEX, l.descriptor(c));
    }

    static String pcClear(Context c) {
        StringBuilder sb = new StringBuilder("adb shell");
        for (Layout l : Layout.ALL) {
            sb.append('\n').append(SHELL_PREFIX).append(" clearall ")
                .append(SelfSetup.XIAOMI_VENDOR_HEX).append(' ').append(l.descriptor(c));
        }
        return sb.toString();
    }
}
