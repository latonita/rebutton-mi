package net.latonita.rebuttonmi.shell;

import android.os.Build;
import android.os.IBinder;
import android.view.InputDevice;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Helper that runs with shell rights (uid 2000), started through adb as
 * {@code CLASSPATH=<apk> app_process /system/bin net.latonita.rebuttonmi.shell.ShellMain <command> [args]}.
 *
 * <p>Talks to the input service binder ({@code IInputManager}) by reflection; methods are
 * found by name and parameter count, never by transaction number.
 *
 * <p>Output protocol: data lines first, then exactly one final status line starting with
 * {@code OK} or {@code ERR}. Exit code 0 on success, non-zero on error.
 *
 * <pre>
 * list                                 id \t descriptor \t vendor \t product \t name \t isExternal \t layout|-
 * layouts                              descriptor \t label
 * set &lt;deviceDescriptor&gt; &lt;layout&gt;      OK &lt;layout&gt;
 * clear &lt;deviceDescriptor&gt; [layout]     OK cleared &lt;newCurrent|-&gt;
 * setall &lt;vendorHex&gt; &lt;layout&gt;          DEV lines, then OK &lt;layout&gt; &lt;deviceCount&gt;
 * clearall &lt;vendorHex&gt; [layout]        DEV lines, then OK cleared &lt;deviceCount&gt;
 * </pre>
 * Vendor/product ids are printed as 0x%04x.
 */
public final class ShellMain {

    /** Name prefix of Xiaomi's BLE remotes ("Xiaomi RC", "Xiaomi RC Consumer Control", ...). */
    static final String REMOTE_NAME_PREFIX = "Xiaomi RC";

    static final int EXIT_OK = 0;
    static final int EXIT_ERR = 1;
    static final int EXIT_USAGE = 2;

    private final Object im;          // IInputManager proxy
    private final Class<?> imClass;   // IInputManager interface

    private ShellMain() throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, "input");
        if (b == null) throw new IllegalStateException("input service not found");
        imClass = Class.forName("android.hardware.input.IInputManager");
        Class<?> stub = Class.forName("android.hardware.input.IInputManager$Stub");
        im = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
    }

    public static void main(String[] args) {
        int code;
        try {
            code = run(args);
        } catch (Throwable t) {
            Throwable c = unwrap(t);
            System.out.println("ERR " + describe(c));
            code = EXIT_ERR;
        }
        System.out.flush();
        System.exit(code);
    }

    private static int run(String[] a) throws Exception {
        if (a.length == 0) return usage();
        String cmd = a[0];
        ShellMain m = new ShellMain();
        switch (cmd) {
            case "list":
                return m.cmdList();
            case "layouts":
                return m.cmdLayouts();
            case "set":
                if (a.length != 3) return usage();
                return m.cmdSet(a[1], a[2]);
            case "clear":
                if (a.length != 2 && a.length != 3) return usage();
                return m.cmdClear(a[1], a.length == 3 ? a[2] : null);
            case "setall":
                if (a.length != 3) return usage();
                return m.cmdSetAll(parseHex(a[1]), a[2]);
            case "clearall":
                if (a.length != 2 && a.length != 3) return usage();
                return m.cmdClearAll(parseHex(a[1]), a.length == 3 ? a[2] : null);
            default:
                return usage();
        }
    }

    private static int usage() {
        System.out.println("ERR usage: list | layouts | set <deviceDescriptor> <layout> | clear <deviceDescriptor> [layout]"
                + " | setall <vendorHex> <layout> | clearall <vendorHex> [layout]");
        return EXIT_USAGE;
    }

    // ------------------------------------------------------------------ commands

    private int cmdList() throws Exception {
        int n = 0;
        for (InputDevice d : devices()) {
            String layout = "-";
            try {
                String cur = getCurrentLayout(identifier(d));
                if (cur != null) layout = cur;
            } catch (Exception e) {
                layout = "?" + describe(unwrap(e)).replace('\t', ' ');
            }
            System.out.println(d.getId() + "\t" + d.getDescriptor() + "\t" + hex(d.getVendorId()) + "\t"
                    + hex(d.getProductId()) + "\t" + clean(d.getName()) + "\t" + isExternal(d) + "\t" + layout);
            n++;
        }
        System.out.println("OK " + n);
        return EXIT_OK;
    }

    private int cmdLayouts() throws Exception {
        Object[] layouts = (Object[]) call("getKeyboardLayouts");
        int n = 0;
        if (layouts != null) {
            for (Object l : layouts) {
                System.out.println(layoutDescriptor(l) + "\t" + clean(layoutLabel(l)));
                n++;
            }
        }
        System.out.println("OK " + n);
        return EXIT_OK;
    }

    private int cmdSet(String deviceDescriptor, String layout) throws Exception {
        InputDevice d = findByDescriptor(deviceDescriptor);
        if (d == null) return err("device not found: " + deviceDescriptor);
        if (!layoutExists(layout)) return err("layout not found: " + layout);
        String result = applyLayout(d, layout);
        if (result != null) return err(result);
        System.out.println("OK " + layout);
        return EXIT_OK;
    }

    private int cmdClear(String deviceDescriptor, String layout) throws Exception {
        InputDevice d = findByDescriptor(deviceDescriptor);
        if (d == null) return err("device not found: " + deviceDescriptor);
        String after = removeLayout(d, layout);
        System.out.println("OK cleared " + (after == null ? "-" : after));
        return EXIT_OK;
    }

    private int cmdSetAll(int vendor, String layout) throws Exception {
        if (!layoutExists(layout)) return err("layout not found: " + layout);
        List<InputDevice> matched = byVendor(vendor);
        if (matched.isEmpty()) return err("no input device with vendor " + hex(vendor) + " named " + REMOTE_NAME_PREFIX + "*");
        Map<String, InputDevice> unique = new LinkedHashMap<>();
        for (InputDevice d : matched) {
            printDev(d);
            unique.putIfAbsent(d.getDescriptor(), d);
        }
        for (InputDevice d : unique.values()) {
            String r = applyLayout(d, layout);
            if (r != null) return err(r + " (device " + d.getDescriptor() + ")");
        }
        // verify every matched node reads back the layout
        for (InputDevice d : matched) {
            String cur = getCurrentLayout(identifier(d));
            if (!layout.equals(cur)) return err("readback mismatch on device " + d.getId() + ": " + cur);
        }
        System.out.println("OK " + layout + " " + matched.size());
        return EXIT_OK;
    }

    private int cmdClearAll(int vendor, String layout) throws Exception {
        List<InputDevice> matched = byVendor(vendor);
        if (matched.isEmpty()) return err("no input device with vendor " + hex(vendor) + " named " + REMOTE_NAME_PREFIX + "*");
        Map<String, InputDevice> unique = new LinkedHashMap<>();
        for (InputDevice d : matched) {
            printDev(d);
            unique.putIfAbsent(d.getDescriptor(), d);
        }
        for (InputDevice d : unique.values()) removeLayout(d, layout);
        System.out.println("OK cleared " + matched.size());
        return EXIT_OK;
    }

    // ------------------------------------------------------------------ layout operations

    /** Sets and reads back; returns null on success or an error text. */
    private String applyLayout(InputDevice d, String layout) throws Exception {
        Object id = identifier(d);
        Method legacySet = find(imClass, "setCurrentKeyboardLayoutForInputDevice", 2);
        if (legacySet != null) {
            legacySet.invoke(im, id, layout);
            String cur = getCurrentLayout(id);
            if (layout.equals(cur)) return null;
            if (Build.VERSION.SDK_INT < 34) return "readback mismatch: " + cur;
        }
        if (Build.VERSION.SDK_INT >= 34) {
            return applyLayoutApi34(id, layout);
        }
        return "unsupported api " + Build.VERSION.SDK_INT + ": setCurrentKeyboardLayoutForInputDevice missing";
    }

    /**
     * Android 14+: layouts are stored per (device, user, IME, IME subtype). Best effort: uses the
     * current IME and subtype of user 0. Not tested on real hardware.
     */
    private String applyLayoutApi34(Object id, String layout) {
        try {
            Method set = find(imClass, "setKeyboardLayoutForInputDevice", 5);
            Method get = find(imClass, "getKeyboardLayoutForInputDevice", 4);
            if (set == null) return "unsupported api " + Build.VERSION.SDK_INT;
            Class<?> smc = Class.forName("android.os.ServiceManager");
            IBinder b = (IBinder) smc.getMethod("getService", String.class).invoke(null, "input_method");
            Class<?> immStub = Class.forName("com.android.internal.view.IInputMethodManager$Stub");
            Object imm = immStub.getMethod("asInterface", IBinder.class).invoke(null, b);
            Object imeInfo = callWithZeros(imm, "getCurrentInputMethodInfoAsUser");
            if (imeInfo == null) return "unsupported api " + Build.VERSION.SDK_INT + ": no current IME";
            Object subtype = null;
            try {
                subtype = callWithZeros(imm, "getCurrentInputMethodSubtype");
            } catch (Exception ignored) {
                // subtype may be null
            }
            set.invoke(im, id, 0, imeInfo, subtype, layout);
            if (get != null) {
                Object r = get.invoke(im, id, 0, imeInfo, subtype);
                String cur = r == null ? null : (r instanceof String ? (String) r : layoutResultDescriptor(r));
                if (!layout.equals(cur)) return "readback mismatch (api " + Build.VERSION.SDK_INT + "): " + cur;
            }
            return null;
        } catch (Throwable t) {
            return "unsupported api " + Build.VERSION.SDK_INT + ": " + describe(unwrap(t));
        }
    }

    /** Removes {@code layout} (or the current one when null); returns the current layout afterwards. */
    private String removeLayout(InputDevice d, String layout) throws Exception {
        Object id = identifier(d);
        String target = layout != null ? layout : getCurrentLayout(id);
        if (target != null) {
            Method rm = find(imClass, "removeKeyboardLayoutForInputDevice", 2);
            if (rm == null) throw new IllegalStateException("unsupported api " + Build.VERSION.SDK_INT);
            rm.invoke(im, id, target);
        }
        return getCurrentLayout(id);
    }

    private String getCurrentLayout(Object identifier) throws Exception {
        Method m = find(imClass, "getCurrentKeyboardLayoutForInputDevice", 1);
        if (m == null) throw new IllegalStateException("getCurrentKeyboardLayoutForInputDevice missing");
        return (String) m.invoke(im, identifier);
    }

    private boolean layoutExists(String descriptor) throws Exception {
        Object[] layouts = (Object[]) call("getKeyboardLayouts");
        if (layouts == null) return false;
        for (Object l : layouts) {
            if (descriptor.equals(layoutDescriptor(l))) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ devices

    private List<InputDevice> devices() throws Exception {
        int[] ids = (int[]) call("getInputDeviceIds");
        Method get = find(imClass, "getInputDevice", 1);
        List<InputDevice> out = new ArrayList<>();
        if (ids == null) return out;
        // Android 11 merges evdev nodes sharing a descriptor (e.g. "Xiaomi RC Keyboard" and
        // "Xiaomi RC Consumer Control") into one InputDevice; its id can be listed twice.
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (int i : ids) {
            if (!seen.add(i)) continue;
            InputDevice d = (InputDevice) get.invoke(im, i);
            if (d != null) out.add(d);
        }
        return out;
    }

    private InputDevice findByDescriptor(String descriptor) throws Exception {
        for (InputDevice d : devices()) {
            if (descriptor.equals(d.getDescriptor())) return d;
        }
        return null;
    }

    private List<InputDevice> byVendor(int vendor) throws Exception {
        List<InputDevice> out = new ArrayList<>();
        for (InputDevice d : devices()) {
            // Only the remote itself: Xiaomi keyboards, gamepads etc. share the vendor id.
            String name = d.getName();
            if (!d.isVirtual() && d.getVendorId() == vendor && name != null && name.startsWith(REMOTE_NAME_PREFIX)) {
                out.add(d);
            }
        }
        return out;
    }

    private static Object identifier(InputDevice d) throws Exception {
        try {
            Method m = InputDevice.class.getMethod("getIdentifier");
            Object r = m.invoke(d);
            if (r != null) return r;
        } catch (NoSuchMethodException ignored) {
            // fall through to constructor
        }
        Class<?> c = Class.forName("android.hardware.input.InputDeviceIdentifier");
        Constructor<?> ctor = c.getConstructor(String.class, int.class, int.class);
        return ctor.newInstance(d.getDescriptor(), d.getVendorId(), d.getProductId());
    }

    private static boolean isExternal(InputDevice d) {
        try {
            return (Boolean) InputDevice.class.getMethod("isExternal").invoke(d);
        } catch (Exception e) {
            return false;
        }
    }

    private static void printDev(InputDevice d) {
        System.out.println("DEV " + d.getId() + " " + d.getDescriptor() + " " + hex(d.getVendorId()) + " "
                + hex(d.getProductId()) + " " + clean(d.getName()));
    }

    // ------------------------------------------------------------------ reflection helpers

    private Object call(String name) throws Exception {
        Method m = find(imClass, name, 0);
        if (m == null) throw new IllegalStateException(name + " missing");
        return m.invoke(im);
    }

    /** Invokes a method by name whose parameters are all int, passing 0 (user 0). */
    private static Object callWithZeros(Object target, String name) throws Exception {
        for (Method m : target.getClass().getMethods()) {
            if (!m.getName().equals(name)) continue;
            Class<?>[] p = m.getParameterTypes();
            Object[] args = new Object[p.length];
            boolean ok = true;
            for (int i = 0; i < p.length; i++) {
                if (p[i] == int.class) args[i] = 0;
                else ok = false;
            }
            if (ok) return m.invoke(target, args);
        }
        throw new NoSuchMethodException(name);
    }

    static Method find(Class<?> c, String name, int paramCount) {
        for (Method m : c.getMethods()) {
            if (m.getName().equals(name) && m.getParameterTypes().length == paramCount) return m;
        }
        return null;
    }

    private static String layoutDescriptor(Object keyboardLayout) throws Exception {
        return (String) keyboardLayout.getClass().getMethod("getDescriptor").invoke(keyboardLayout);
    }

    private static String layoutLabel(Object keyboardLayout) throws Exception {
        return (String) keyboardLayout.getClass().getMethod("getLabel").invoke(keyboardLayout);
    }

    private static String layoutResultDescriptor(Object r) {
        try {
            return (String) r.getClass().getMethod("getLayoutDescriptor").invoke(r);
        } catch (Exception e) {
            return String.valueOf(r);
        }
    }

    // ------------------------------------------------------------------ misc

    private static int err(String msg) {
        System.out.println("ERR " + msg);
        return EXIT_ERR;
    }

    private static Throwable unwrap(Throwable t) {
        while ((t instanceof InvocationTargetException) && t.getCause() != null) t = t.getCause();
        return t;
    }

    private static String describe(Throwable t) {
        String name = t.getClass().getSimpleName();
        if (t instanceof SecurityException) name = "permission denied";
        String msg = t.getMessage();
        return clean(msg == null ? name : name + ": " + msg);
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
    }

    static String hex(int v) {
        return String.format("0x%04x", v);
    }

    static int parseHex(String s) {
        String t = s.trim().toLowerCase();
        if (t.startsWith("0x")) t = t.substring(2);
        return Integer.parseInt(t, 16);
    }
}
