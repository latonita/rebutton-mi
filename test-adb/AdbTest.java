import net.latonita.rebuttonmi.adb.AdbConnection;
import net.latonita.rebuttonmi.adb.AdbKey;
import net.latonita.rebuttonmi.adb.SelfSetup;

import java.io.File;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * Desktop tests for net.latonita.rebuttonmi.adb.
 *
 *   java -cp out/jvm AdbTest offline            key generation, signing, pubkey vs ~/.android/adbkey.pub
 *   java -cp out/jvm AdbTest device <host> [port] [apkPath] [layout]
 *                                               connect with ~/.android/adbkey (must already be authorized),
 *                                               getprop, then SelfSetup.listDevices + applyLayout
 */
public class AdbTest {

    static int failures = 0;

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "offline";
        if (mode.equals("offline")) {
            offline();
        } else if (mode.equals("cmd")) {
            // AdbTest cmd <host> <shell command>: run one command through our client
            try (AdbConnection c = AdbConnection.connect(args[1], 5555, AdbKey.load(new File(adbDir(), "adbkey")), 5_000)) {
                System.out.print(c.shell(args[2]));
            }
            return;
        } else if (mode.equals("device")) {
            device(args);
        } else {
            System.out.println("usage: AdbTest offline | device <host> [port] [apkPath] [layout]");
            System.exit(2);
        }
        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILURE(S)");
        System.exit(failures == 0 ? 0 : 1);
    }

    static File adbDir() {
        return new File(System.getProperty("user.home"), ".android");
    }

    static void check(String what, boolean ok, String detail) {
        System.out.println((ok ? "PASS " : "FAIL ") + what + (detail == null ? "" : "  [" + detail + "]"));
        if (!ok) failures++;
    }

    // ------------------------------------------------------------------ offline

    static void offline() throws Exception {
        // 1. Public key encoding of the existing adbkey must equal adbkey.pub (written by the real adb).
        File priv = new File(adbDir(), "adbkey");
        File pub = new File(adbDir(), "adbkey.pub");
        if (priv.exists() && pub.exists()) {
            AdbKey key = AdbKey.load(priv);
            String expected = new String(Files.readAllBytes(pub.toPath()), StandardCharsets.UTF_8).trim();
            String expectedB64 = expected.split(" ")[0];
            String expectedName = expected.substring(expectedB64.length()).trim();
            String ours = key.getAdbPublicKey(expectedName);
            String oursB64 = ours.split(" ")[0];
            check("mincrypt pubkey of adbkey == adbkey.pub base64", oursB64.equals(expectedB64),
                    "len " + oursB64.length() + " vs " + expectedB64.length() + ", prefix " + oursB64.substring(0, 24));
            check("full line == adbkey.pub line", ours.equals(expected), null);
            byte[] raw = Base64.getDecoder().decode(expectedB64);
            check("decoded struct is 524 bytes", raw.length == 524, String.valueOf(raw.length));
            checkSignature("adbkey", key, priv);
        } else {
            System.out.println("SKIP no ~/.android/adbkey(.pub)");
        }

        // 2. Key generation, save, reload.
        File tmp = File.createTempFile("rb-adbkey", ".pem");
        tmp.delete();
        try {
            AdbKey g = AdbKey.loadOrCreate(tmp);
            check("generated key file exists", tmp.exists(), tmp.toString());
            check("generated key is 2048 bit", g.getModulus().bitLength() == 2048, String.valueOf(g.getModulus().bitLength()));
            String pem = new String(Files.readAllBytes(tmp.toPath()), StandardCharsets.US_ASCII);
            check("saved as PEM PKCS#8", pem.startsWith("-----BEGIN PRIVATE KEY-----"), null);
            AdbKey r = AdbKey.loadOrCreate(tmp);
            check("reload gives same modulus", r.getModulus().equals(g.getModulus()), null);
            check("reload gives same pubkey", r.getAdbPublicKey("a@b").equals(g.getAdbPublicKey("a@b")), null);
            checkMincryptFields(g);
            checkSignature("generated", g, tmp);
        } finally {
            tmp.delete();
        }

        // 3. Command building / quoting.
        String cmd = SelfSetup.buildCommand("/data/app/x y/base.apk", "setall", "2717", "a/b'c/d");
        check("buildCommand quoting", cmd.equals("CLASSPATH='/data/app/x y/base.apk' app_process /system/bin "
                + "net.latonita.rebuttonmi.shell.ShellMain 'setall' '2717' 'a/b'\\''c/d'; echo \"EXIT=$?\""), cmd);
    }

    /** Our raw-RSA signature must equal JCE NONEwithRSA over SHA1-DigestInfo || token. */
    static void checkSignature(String label, AdbKey key, File pemFile) throws Exception {
        byte[] token = new byte[20];
        new java.util.Random(42).nextBytes(token);
        byte[] ours = key.sign(token);

        String pem = new String(Files.readAllBytes(pemFile.toPath()), StandardCharsets.US_ASCII)
                .replaceAll("-----[^-]+-----", "").replaceAll("\\s", "");
        PrivateKey pk = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
        byte[] digestInfo = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};
        byte[] t = Arrays.copyOf(digestInfo, digestInfo.length + token.length);
        System.arraycopy(token, 0, t, digestInfo.length, token.length);
        Signature s = Signature.getInstance("NONEwithRSA");
        s.initSign(pk);
        s.update(t);
        byte[] jce = s.sign();
        check(label + ": signature == JCE NONEwithRSA(DigestInfo||token)", Arrays.equals(ours, jce), ours.length + " bytes");
    }

    /** Independent check of n0inv and rr fields. */
    static void checkMincryptFields(AdbKey k) {
        byte[] b = k.getMincryptPublicKey();
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int len = bb.getInt();
        long n0inv = bb.getInt() & 0xffffffffL;
        long n0 = bb.getInt(8) & 0xffffffffL;
        check("len == 64", len == 64, String.valueOf(len));
        check("n0 * n0inv == -1 mod 2^32", ((n0 * n0inv) & 0xffffffffL) == 0xffffffffL, null);
        BigInteger exp = BigInteger.valueOf(bb.getInt(4 + 4 + 256 + 256));
        check("exponent == 65537", exp.intValue() == 65537, exp.toString());
    }

    // ------------------------------------------------------------------ device

    static void device(String[] a) throws Exception {
        if (a.length < 2) throw new IllegalArgumentException("host required");
        String host = a[1];
        int port = a.length > 2 ? Integer.parseInt(a[2]) : 5555;
        String apk = a.length > 3 ? a[3] : "/data/local/tmp/rb-shell.jar";
        String layout = a.length > 4 ? a[4] : "dev.remotekeys/dev.remotekeys.KeyboardLayoutsReceiver/remote_overlay";
        File keyFile = new File(adbDir(), "adbkey");
        // Never let SelfSetup generate a fresh key here: that would pop up an unattended Allow prompt.
        if (!keyFile.exists()) throw new IllegalStateException("missing " + keyFile + "; refusing to generate a new key");

        AdbKey key = AdbKey.load(keyFile);
        long t0 = System.currentTimeMillis();
        try (AdbConnection c = AdbConnection.connect(host, port, key, 5_000,
                () -> System.out.println("!! device asks for Allow: key not authorized"))) {
            System.out.println("connected in " + (System.currentTimeMillis() - t0) + " ms, banner: " + c.getDeviceBanner());
            String dev = c.shell("getprop ro.product.device").trim();
            check("getprop ro.product.device == soul", dev.equals("soul"), dev);
            String two = c.shell("echo one; echo two >&2").trim();
            check("second command on same connection", two.contains("one") && two.contains("two"), two.replace('\n', '|'));
        }

        SelfSetup.setAuthTimeoutMs(5_000);
        SelfSetup.Listener l = (s, m) -> System.out.println("  state " + s + ": " + m);

        SelfSetup.Result list = SelfSetup.listDevices(host, port, keyFile, apk, l);
        System.out.println(list.output);
        check("listDevices success", list.success, list.toString());
        for (SelfSetup.Device d : list.devices) System.out.println("  device " + d);

        SelfSetup.Result r = SelfSetup.applyLayout(host, port, keyFile, apk, SelfSetup.XIAOMI_VENDOR_HEX, layout, l);
        System.out.println(r.output);
        check("applyLayout success", r.success, r.toString());
        check("applyLayout matched a device", !r.devices.isEmpty(), String.valueOf(r.devices.size()));

        SelfSetup.Result bad = SelfSetup.applyLayout(host, port, keyFile, apk, SelfSetup.XIAOMI_VENDOR_HEX, "no/such/layout", l);
        check("unknown layout reported as helper ERR", !bad.success && bad.errorKind == null
                && bad.message.startsWith("layout not found"), bad.toString());

        SelfSetup.Result refused = SelfSetup.listDevices(host, 1, keyFile, apk, l);
        check("closed port -> CONNECTION_REFUSED", refused.errorKind == net.latonita.rebuttonmi.adb.AdbException.Kind.CONNECTION_REFUSED,
                refused.toString());
    }
}
