package net.latonita.rebuttonmi.adb;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Connects to the device's own adbd and runs {@code net.latonita.rebuttonmi.shell.ShellMain} with shell rights
 * via {@code app_process}. Every method blocks: call from a background thread.
 */
public final class SelfSetup {

    public enum State { CONNECTING, WAITING_FOR_ALLOW, RUNNING, DONE, ERROR }

    /** Progress callback; called on the calling (background) thread. */
    public interface Listener {
        void onState(State state, String message);
    }

    /** One input device as reported by {@code ShellMain list}. */
    public static final class Device {
        public final int id;
        public final String descriptor;
        public final int vendorId;
        public final int productId;
        public final String name;
        public final boolean external;
        /** Current keyboard layout descriptor, or null if none. */
        public final String currentLayout;

        Device(int id, String descriptor, int vendorId, int productId, String name, boolean external, String layout) {
            this.id = id;
            this.descriptor = descriptor;
            this.vendorId = vendorId;
            this.productId = productId;
            this.name = name;
            this.external = external;
            this.currentLayout = layout;
        }

        @Override
        public String toString() {
            return id + " " + name + " " + String.format("%04x:%04x", vendorId, productId) + " " + descriptor
                    + " layout=" + currentLayout;
        }
    }

    public static final class Result {
        /** True if connected, the helper ran, and its final status line was OK. */
        public final boolean success;
        /** Final status line without "OK "/"ERR " prefix, or a connection error description. */
        public final String message;
        /** Set when the failure came from the adb connection; null otherwise. */
        public final AdbException.Kind errorKind;
        /** Raw helper output (empty if the helper never ran). */
        public final String output;
        /** Parsed devices: filled by listDevices; for applyLayout/clearAll the matched devices (id, descriptor, vendor, product, name only). */
        public final List<Device> devices;

        Result(boolean success, String message, AdbException.Kind kind, String output, List<Device> devices) {
            this.success = success;
            this.message = message;
            this.errorKind = kind;
            this.output = output;
            this.devices = Collections.unmodifiableList(devices);
        }

        @Override
        public String toString() {
            return (success ? "OK " : "ERR ") + (errorKind != null ? errorKind + " " : "") + message;
        }
    }

    public static final String XIAOMI_VENDOR_HEX = "2717";
    public static final String SHELL_MAIN_CLASS = "net.latonita.rebuttonmi.shell.ShellMain";

    private static volatile int authTimeoutMs = AdbConnection.DEFAULT_AUTH_TIMEOUT_MS;

    private SelfSetup() {}

    private static volatile AdbConnection.Canceller current;

    /**
     * Aborts the call in progress (if any) from any thread, e.g. while it waits for "Allow":
     * adbd sends nothing when the user denies, so otherwise the call waits for the auth timeout.
     * The aborted call returns a failed Result.
     */
    public static void cancel() {
        AdbConnection.Canceller c = current;
        if (c != null) c.cancel();
    }

    /** Changes how long the next calls wait for the user to press "Allow" (default 60 s). */
    public static void setAuthTimeoutMs(int ms) {
        authTimeoutMs = ms;
    }

    /** Applies {@code layoutDescriptor} to every non-virtual input device with vendor {@code vendorHex}. */
    public static Result applyLayout(String host, int port, File keyFile, String apkPath, String vendorHex,
            String layoutDescriptor, Listener l) {
        return runHelper(host, port, keyFile, apkPath, l, "setall", vendorHex, layoutDescriptor);
    }

    /**
     * Removes {@code layoutDescriptor} from every device with that vendor. If {@code layoutDescriptor}
     * is null, removes whatever layout is current on those devices.
     */
    public static Result clearAll(String host, int port, File keyFile, String apkPath, String vendorHex,
            String layoutDescriptor, Listener l) {
        if (layoutDescriptor == null) {
            return runHelper(host, port, keyFile, apkPath, l, "clearall", vendorHex);
        }
        return runHelper(host, port, keyFile, apkPath, l, "clearall", vendorHex, layoutDescriptor);
    }

    /** Lists input devices; see {@link Result#devices}. */
    public static Result listDevices(String host, int port, File keyFile, String apkPath, Listener l) {
        return runHelper(host, port, keyFile, apkPath, l, "list");
    }

    /** Runs any ShellMain command and parses its status line. */
    public static Result runHelper(String host, int port, File keyFile, String apkPath, Listener l, String... args) {
        return runHelper(host, port, keyFile, apkPath, l, new AdbConnection.Canceller(), args);
    }

    /**
     * As {@link #runHelper(String, int, File, String, Listener, String...)}, abortable through the
     * caller's own {@code canceller} (one per call). The canceller is registered before the key is
     * loaded or generated, so a cancel during key generation is honoured too.
     */
    public static Result runHelper(String host, int port, File keyFile, String apkPath, Listener l,
            AdbConnection.Canceller canceller, String... args) {
        final Listener listener = l != null ? l : (s, m) -> { };
        current = canceller;
        AdbConnection conn = null;
        try {
            listener.onState(State.CONNECTING, host + ":" + port);
            AdbKey key;
            try {
                key = AdbKey.loadOrCreate(keyFile);
            } catch (IOException e) {
                return fail(listener, AdbException.Kind.IO, "Cannot load or create key " + keyFile + ": " + e.getMessage(), "");
            }
            if (canceller.isCancelled()) return fail(listener, AdbException.Kind.IO, "cancelled", "");
            conn = AdbConnection.connect(host, port, key, authTimeoutMs,
                    () -> listener.onState(State.WAITING_FOR_ALLOW, "Press Allow on the TV"), canceller);
            String cmd = buildCommand(apkPath, args);
            listener.onState(State.RUNNING, args.length > 0 ? args[0] : "");
            String out = conn.shell(cmd);
            Result r = parse(out, args.length > 0 && "list".equals(args[0]));
            listener.onState(r.success ? State.DONE : State.ERROR, r.message);
            return r;
        } catch (AdbException e) {
            return fail(listener, e.getKind(), e.getMessage(), "");
        } catch (RuntimeException e) {
            return fail(listener, null, String.valueOf(e), "");
        } finally {
            if (conn != null) conn.close();
        }
    }

    /** {@code CLASSPATH='<apk>' app_process /system/bin net.latonita.rebuttonmi.shell.ShellMain 'arg'...; echo "EXIT=$?"} */
    public static String buildCommand(String apkPath, String... args) {
        StringBuilder sb = new StringBuilder();
        sb.append("CLASSPATH=").append(quote(apkPath)).append(" app_process /system/bin ").append(SHELL_MAIN_CLASS);
        for (String a : args) sb.append(' ').append(quote(a));
        sb.append("; echo \"EXIT=$?\"");
        return sb.toString();
    }

    /** POSIX single-quote quoting. */
    public static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    static Result parse(String out, boolean isList) {
        List<Device> devices = new ArrayList<>();
        String status = null;
        Integer exit = null;
        for (String raw : out.split("\n")) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            if (line.startsWith("EXIT=")) {
                try {
                    exit = Integer.parseInt(line.substring(5).trim());
                } catch (NumberFormatException ignored) {
                    // keep null
                }
            } else if (line.equals("OK") || line.startsWith("OK ") || line.startsWith("ERR")) {
                status = line;
            } else if (line.startsWith("DEV ")) {
                String[] f = line.split(" ", 6);
                if (f.length >= 5) {
                    devices.add(new Device(parseIntSafe(f[1]), f[2], parseHexSafe(f[3]), parseHexSafe(f[4]),
                            f.length > 5 ? f[5] : "", false, null));
                }
            } else if (isList) {
                String[] f = line.split("\t", -1);
                if (f.length == 7) {
                    devices.add(new Device(parseIntSafe(f[0]), f[1], parseHexSafe(f[2]), parseHexSafe(f[3]), f[4],
                            "true".equals(f[5]), "-".equals(f[6]) ? null : f[6]));
                }
            }
        }
        if (status == null) {
            String msg = out.trim().isEmpty() ? "helper produced no output" : "unexpected helper output: " + firstLines(out);
            return new Result(false, msg, null, out, devices);
        }
        boolean ok = status.startsWith("OK") && (exit == null || exit == 0);
        String msg = status.startsWith("OK") ? status.substring(2).trim() : status.substring(3).trim();
        if (status.startsWith("OK") && !ok) msg = "helper exit code " + exit + ": " + msg;
        return new Result(ok, msg, null, out, devices);
    }

    private static Result fail(Listener l, AdbException.Kind kind, String msg, String out) {
        try {
            l.onState(State.ERROR, msg);
        } catch (RuntimeException ignored) {
            // listener problems are not our problem
        }
        return new Result(false, msg, kind, out, new ArrayList<>());
    }

    private static String firstLines(String s) {
        String t = s.trim();
        return t.length() > 300 ? t.substring(0, 300) + "..." : t;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int parseHexSafe(String s) {
        try {
            String t = s.trim().toLowerCase();
            if (t.startsWith("0x")) t = t.substring(2);
            return Integer.parseInt(t, 16);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
