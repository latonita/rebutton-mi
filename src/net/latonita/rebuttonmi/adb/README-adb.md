# net.latonita.rebuttonmi.adb / net.latonita.rebuttonmi.shell — public API

Plain Java, no Android APIs in `net.latonita.rebuttonmi.adb` (runs on a desktop JVM too).
`net.latonita.rebuttonmi.shell.ShellMain` runs on the device under `app_process` with shell rights.
All `adb` calls block: run them on a background thread.

## SelfSetup (what the app calls)

```java
import net.latonita.rebuttonmi.adb.SelfSetup;
import net.latonita.rebuttonmi.adb.AdbException;

SelfSetup.Result r = SelfSetup.applyLayout(
        "127.0.0.1", 5555,
        new File(context.getFilesDir(), "adbkey"),     // created on first use (PEM PKCS#8, 2048-bit RSA)
        context.getApplicationInfo().sourceDir,         // APK path; shell uid can read it
        SelfSetup.XIAOMI_VENDOR_HEX,                    // "2717"
        "net.latonita.rebuttonmi/net.latonita.rebuttonmi.KeyboardLayoutsReceiver/<layoutName>",  // pkg/receiverClass/layoutName
        (state, msg) -> { /* background thread: post to UI */ });

if (r.success) { ... } else if (r.errorKind == AdbException.Kind.CONNECTION_REFUSED) { ... }
```

```java
public final class SelfSetup {
    public enum State { CONNECTING, WAITING_FOR_ALLOW, RUNNING, DONE, ERROR }
    public interface Listener { void onState(State state, String message); }

    public static final String XIAOMI_VENDOR_HEX = "2717";
    public static final String SHELL_MAIN_CLASS = "net.latonita.rebuttonmi.shell.ShellMain";

    public static void setAuthTimeoutMs(int ms);   // default 60000; time to wait for "Allow"
    public static void cancel();                   // any thread: abort the call in progress (closes the socket)

    public static Result applyLayout(String host, int port, File keyFile, String apkPath,
                                     String vendorHex, String layoutDescriptor, Listener l);
    // layoutDescriptor == null removes whatever layout is current on those devices
    public static Result clearAll(String host, int port, File keyFile, String apkPath,
                                  String vendorHex, String layoutDescriptor, Listener l);
    public static Result listDevices(String host, int port, File keyFile, String apkPath, Listener l);
    public static Result runHelper(String host, int port, File keyFile, String apkPath,
                                   Listener l, String... shellMainArgs);

    public static String buildCommand(String apkPath, String... args); // shell command line used
    public static String quote(String s);                              // POSIX single-quote

    public static final class Result {
        public final boolean success;
        public final String message;              // text after OK/ERR, or connection error text
        public final AdbException.Kind errorKind; // non-null only when the adb connection failed
        public final String output;               // raw helper output
        public final List<Device> devices;        // list: all devices; setall/clearall: matched devices
    }
    public static final class Device {
        public final int id; public final String descriptor;
        public final int vendorId, productId; public final String name;
        public final boolean external;            // only filled by listDevices
        public final String currentLayout;        // null if none; only filled by listDevices
    }
}
```

Listener sequence: `CONNECTING` -> (`WAITING_FOR_ALLOW` only if the key is not yet trusted) ->
`RUNNING` -> `DONE` or `ERROR`. `ERROR` can come at any point; the same text is in `Result.message`.

How to tell failures apart (`Result.errorKind`):

| errorKind            | meaning / what to tell the user                                        |
|----------------------|-------------------------------------------------------------------------|
| `CONNECTION_REFUSED` | nothing on port 5555: enable Developer options -> Network debugging     |
| `AUTH_TIMEOUT`       | prompt shown but "Allow" not pressed within the timeout                 |
| `AUTH_REJECTED`      | adbd closed the connection during auth (prompt denied)                  |
| `TLS_REQUIRED`       | device only speaks TLS "Wireless debugging"; not supported              |
| `TIMEOUT`            | helper did not finish within 60 s                                       |
| `PROTOCOL`, `OPEN_FAILED`, `IO` | other failures; show `message`                               |
| `null` + !success    | connected fine, helper said `ERR ...` (e.g. `layout not found: ...` when the receiver/layout is not registered, `no input device with vendor 0x2717`) |

## Lower level

```java
AdbKey key = AdbKey.loadOrCreate(File f);     // or AdbKey.load(f) / AdbKey.fromPem(String) / AdbKey.generate()
key.save(File f);
String pub = key.getAdbPublicKey("user@host"); // same text as adbkey.pub (without newline)
byte[] sig = key.sign(byte[] token);

AdbConnection c = AdbConnection.connect(host, port, key, authTimeoutMs);              // throws AdbException
AdbConnection c = AdbConnection.connect(host, port, key, authTimeoutMs, () -> {...}); // AuthListener
AdbConnection c = AdbConnection.connect(host, port, key, authTimeoutMs, listener, canceller); // canceller.cancel() aborts from another thread
String out = c.shell("getprop ro.product.device");   // 60 s timeout; shell(cmd, timeoutMs) also exists
c.close();
```

`AdbException extends IOException`, `getKind()` returns the `Kind` above.

## ShellMain protocol

`CLASSPATH=<apk> app_process /system/bin net.latonita.rebuttonmi.shell.ShellMain <cmd> [args]`

Data lines, then one final line `OK ...` or `ERR ...`; exit code 0 / non-zero.

| command | output |
|---|---|
| `list` | `id\tdescriptor\t0xVVVV\t0xPPPP\tname\tisExternal\tlayout-or--` per device, then `OK <count>` |
| `layouts` | `descriptor\tlabel` per layout, then `OK <count>` |
| `set <devDescriptor> <layout>` | `OK <layout>` (read back) |
| `clear <devDescriptor> [layout]` | `OK cleared <currentAfter-or-->` |
| `setall <vendorHex> <layout>` | `DEV <id> <descriptor> 0xVVVV 0xPPPP <name>` per matched device, then `OK <layout> <count>` |
| `clearall <vendorHex> [layout]` | `DEV ...` lines, then `OK cleared <count>` |

`set`/`setall` refuse a layout that is not in `getKeyboardLayouts()` (`ERR layout not found: ...`).
API 30-33 use `setCurrentKeyboardLayoutForInputDevice`; API 34+ is best effort (untested).

Note (verified on Xiaomi TV Stick 4K, Android 11): the remote's two evdev nodes
("Xiaomi RC Keyboard" and "Xiaomi RC Consumer Control", descriptor
a70fab98443e7423a286e2c4b9f02e44b3652f4a, 0x2717:0x32b9) are merged by InputReader into ONE
InputDevice (id 5), so `setall 2717 ...` reports `OK <layout> 1`. The stored layout key is
vendor/product based, so it covers both nodes.

## Later additions

- `SelfSetup.runHelper(host, port, keyFile, apkPath, listener, AdbConnection.Canceller canceller, args...)`:
  the canceller is per call and is registered before the key is loaded or generated; `canceller.cancel()`
  aborts from any thread (the call returns a failed Result). `SelfSetup.cancel()` cancels the latest call.
- `AdbKey.getFingerprint()`: MD5 of the mincrypt public key blob, uppercase hex with colons, as shown
  in Android's "Allow USB debugging?" dialog.
- `AdbKey.save()` replaces the file atomically (`Files.move` with `ATOMIC_MOVE`, `REPLACE_EXISTING`).
- ShellMain `setall`/`clearall` only touch non-virtual devices with the vendor **and** a name starting
  with `Xiaomi RC`, so Xiaomi keyboards and gamepads are left alone.
