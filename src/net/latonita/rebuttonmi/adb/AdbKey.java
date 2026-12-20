package net.latonita.rebuttonmi.adb;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/**
 * RSA key pair used to authenticate against adbd.
 *
 * <p>Stored on disk as PEM PKCS#8 ("-----BEGIN PRIVATE KEY-----"), the same format as
 * {@code ~/.android/adbkey}. PEM PKCS#1 ("BEGIN RSA PRIVATE KEY") is also accepted when loading.
 */
public final class AdbKey {

    /** ASN.1 DigestInfo prefix for SHA-1; adbd's token is treated as an already computed SHA-1 hash. */
    private static final byte[] SHA1_DIGEST_INFO = {
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };

    private final RSAPrivateKey privateKey;
    private final BigInteger modulus;
    private final BigInteger publicExponent;

    private AdbKey(RSAPrivateKey key, BigInteger publicExponent) {
        this.privateKey = key;
        this.modulus = key.getModulus();
        this.publicExponent = publicExponent;
    }

    // ------------------------------------------------------------------ loading / creation

    /** Loads the key from {@code file}; if the file does not exist, generates a 2048-bit key and saves it there. */
    public static synchronized AdbKey loadOrCreate(File file) throws IOException {
        if (file.exists()) {
            return load(file);
        }
        AdbKey key = generate();
        key.save(file);
        return key;
    }

    /** Loads a PEM private key (PKCS#8 or PKCS#1). */
    public static AdbKey load(File file) throws IOException {
        String pem = new String(Files.readAllBytes(file.toPath()), StandardCharsets.US_ASCII);
        return fromPem(pem);
    }

    /** Parses a PEM private key (PKCS#8 "PRIVATE KEY" or PKCS#1 "RSA PRIVATE KEY"). */
    public static AdbKey fromPem(String pem) throws IOException {
        boolean pkcs1 = pem.contains("BEGIN RSA PRIVATE KEY");
        StringBuilder b64 = new StringBuilder();
        for (String line : pem.split("\r?\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("-----")) continue;
            b64.append(line);
        }
        byte[] der;
        try {
            der = Base64.getDecoder().decode(b64.toString());
        } catch (IllegalArgumentException e) {
            throw new IOException("Key file is not valid PEM", e);
        }
        if (pkcs1) der = wrapPkcs1InPkcs8(der);
        try {
            KeyFactory kf = KeyFactory.getInstance("RSA");
            PrivateKey pk = kf.generatePrivate(new PKCS8EncodedKeySpec(der));
            if (pk instanceof RSAPrivateCrtKey) {
                RSAPrivateCrtKey crt = (RSAPrivateCrtKey) pk;
                return new AdbKey(crt, crt.getPublicExponent());
            }
            if (!(pk instanceof RSAPrivateKey)) {
                throw new IOException("Key is not an RSA private key");
            }
            // Some providers (Android's Conscrypt) hand back a key object that does not
            // implement RSAPrivateCrtKey even though the PKCS#8 data carries the CRT fields.
            // Ask the factory for the CRT spec to recover the public exponent.
            BigInteger e = null;
            try {
                java.security.spec.RSAPrivateCrtKeySpec spec =
                        kf.getKeySpec(pk, java.security.spec.RSAPrivateCrtKeySpec.class);
                e = spec.getPublicExponent();
            } catch (GeneralSecurityException | RuntimeException ignored) {
                // fall through
            }
            if (e == null || e.signum() <= 0) e = BigInteger.valueOf(65537); // adb keys always use F4
            return new AdbKey((RSAPrivateKey) pk, e);
        } catch (GeneralSecurityException e) {
            throw new IOException("Cannot parse RSA private key", e);
        }
    }

    /** Generates a new 2048-bit RSA key (exponent 65537). Not saved; call {@link #save(File)}. */
    public static AdbKey generate() throws IOException {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            RSAPrivateCrtKey k = (RSAPrivateCrtKey) g.generateKeyPair().getPrivate();
            return new AdbKey(k, k.getPublicExponent());
        } catch (GeneralSecurityException e) {
            throw new IOException("RSA key generation failed", e);
        }
    }

    /** Writes the private key as PEM PKCS#8. Writes to a temp file first, then renames. */
    public void save(File file) throws IOException {
        byte[] der = privateKey.getEncoded();
        if (der == null) throw new IOException("Private key cannot be encoded");
        String b64 = Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(der);
        String pem = "-----BEGIN PRIVATE KEY-----\n" + b64 + "\n-----END PRIVATE KEY-----\n";
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Cannot create directory " + parent);
        }
        File tmp = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(pem.getBytes(StandardCharsets.US_ASCII));
            out.getFD().sync();
        }
        // Atomic replace; the old key is never deleted first, so a crash leaves either key intact.
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Fingerprint as Android's "Allow USB debugging?" dialog shows it: MD5 of the decoded
     * mincrypt public key blob, uppercase hex bytes separated by colons.
     */
    public String getFingerprint() {
        try {
            byte[] d = java.security.MessageDigest.getInstance("MD5").digest(getMincryptPublicKey());
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                if (sb.length() > 0) sb.append(':');
                sb.append(String.format("%02X", b & 0xff));
            }
            return sb.toString();
        } catch (GeneralSecurityException e) {
            return "?";
        }
    }

    // ------------------------------------------------------------------ adb operations

    /**
     * Signs an adbd AUTH token: PKCS#1 v1.5 type-1 padding over SHA1-DigestInfo || token,
     * followed by the raw RSA private-key operation. Equivalent to OpenSSL
     * {@code RSA_sign(NID_sha1, token, ...)} as used by the adb host.
     */
    public byte[] sign(byte[] token) {
        int k = (modulus.bitLength() + 7) / 8;
        int tLen = SHA1_DIGEST_INFO.length + token.length;
        if (tLen > k - 11) throw new IllegalArgumentException("token too long");
        byte[] em = new byte[k];
        em[0] = 0x00;
        em[1] = 0x01;
        int psEnd = k - tLen - 1;
        for (int i = 2; i < psEnd; i++) em[i] = (byte) 0xff;
        em[psEnd] = 0x00;
        System.arraycopy(SHA1_DIGEST_INFO, 0, em, psEnd + 1, SHA1_DIGEST_INFO.length);
        System.arraycopy(token, 0, em, psEnd + 1 + SHA1_DIGEST_INFO.length, token.length);

        BigInteger m = new BigInteger(1, em);
        BigInteger s = rsaPrivate(m);
        return toFixedLength(s, k);
    }

    private BigInteger rsaPrivate(BigInteger m) {
        if (privateKey instanceof RSAPrivateCrtKey) {
            RSAPrivateCrtKey c = (RSAPrivateCrtKey) privateKey;
            BigInteger p = c.getPrimeP(), q = c.getPrimeQ();
            if (p != null && q != null && p.signum() > 0 && q.signum() > 0) {
                BigInteger m1 = m.mod(p).modPow(c.getPrimeExponentP(), p);
                BigInteger m2 = m.mod(q).modPow(c.getPrimeExponentQ(), q);
                BigInteger h = c.getCrtCoefficient().multiply(m1.subtract(m2)).mod(p);
                return m2.add(h.multiply(q));
            }
        }
        return m.modPow(privateKey.getPrivateExponent(), modulus);
    }

    /**
     * Public key in adb's format: base64 of the mincrypt RSAPublicKey struct, a space and
     * {@code name} (conventionally "user@host"). This is the content of {@code adbkey.pub}
     * without the trailing newline.
     */
    public String getAdbPublicKey(String name) {
        return Base64.getEncoder().encodeToString(getMincryptPublicKey()) + " " + name;
    }

    /** Raw mincrypt RSAPublicKey struct: len, n0inv, n[len], rr[len], exponent (little-endian 32-bit). */
    public byte[] getMincryptPublicKey() {
        int bits = modulus.bitLength();
        int words = (bits + 31) / 32;
        ByteBuffer bb = ByteBuffer.allocate(4 + 4 + words * 4 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN);
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = modulus.mod(r32).modInverse(r32).negate().mod(r32);
        BigInteger rr = BigInteger.ONE.shiftLeft(words * 32 * 2).mod(modulus);
        bb.putInt(words);
        bb.putInt(n0inv.intValue());
        putWords(bb, modulus, words);
        putWords(bb, rr, words);
        bb.putInt(publicExponent.intValue());
        return bb.array();
    }

    public BigInteger getModulus() {
        return modulus;
    }

    // ------------------------------------------------------------------ helpers

    private static void putWords(ByteBuffer bb, BigInteger v, int words) {
        BigInteger mask = BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE);
        for (int i = 0; i < words; i++) {
            bb.putInt(v.shiftRight(32 * i).and(mask).intValue());
        }
    }

    private static byte[] toFixedLength(BigInteger v, int len) {
        byte[] raw = v.toByteArray();
        if (raw.length == len) return raw;
        byte[] out = new byte[len];
        if (raw.length > len) {
            System.arraycopy(raw, raw.length - len, out, 0, len);
        } else {
            System.arraycopy(raw, 0, out, len - raw.length, raw.length);
        }
        return out;
    }

    /** PKCS#8 PrivateKeyInfo { version 0, AlgorithmIdentifier rsaEncryption, OCTET STRING pkcs1 }. */
    private static byte[] wrapPkcs1InPkcs8(byte[] pkcs1) {
        byte[] version = {0x02, 0x01, 0x00};
        byte[] algId = {
            0x30, 0x0d, 0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x01, 0x05, 0x00
        };
        byte[] octet = derTlv(0x04, pkcs1);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(version, 0, version.length);
        body.write(algId, 0, algId.length);
        body.write(octet, 0, octet.length);
        return derTlv(0x30, body.toByteArray());
    }

    private static byte[] derTlv(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int len = content.length;
        if (len < 0x80) {
            out.write(len);
        } else if (len < 0x100) {
            out.write(0x81);
            out.write(len);
        } else if (len < 0x10000) {
            out.write(0x82);
            out.write(len >> 8);
            out.write(len);
        } else {
            out.write(0x83);
            out.write(len >> 16);
            out.write(len >> 8);
            out.write(len);
        }
        out.write(content, 0, content.length);
        return out.toByteArray();
    }
}
