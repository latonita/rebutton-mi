package net.latonita.rebuttonmi.adb;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Minimal client for the legacy (unencrypted) adb TCP protocol as spoken by adbd on port 5555.
 *
 * <p>Usage: {@code connect(...)}, then any number of {@link #shell(String)} calls, then
 * {@link #close()}. All public methods are synchronized; one command runs at a time.
 * Blocking; never call it on the UI thread.
 */
public final class AdbConnection implements Closeable {

    /** Notified while authentication waits for the user to accept the key on the TV. */
    public interface AuthListener {
        /** The public key was sent; the TV now shows "Allow USB debugging?". */
        void onWaitingForUserAllow();
    }

    public static final int DEFAULT_PORT = 5555;
    public static final int DEFAULT_AUTH_TIMEOUT_MS = 60_000;
    public static final int DEFAULT_COMMAND_TIMEOUT_MS = 60_000;
    public static final int CONNECT_TIMEOUT_MS = 5_000;
    /** Time allowed for adbd to answer CNXN / AUTH signature (not the user prompt). */
    private static final int HANDSHAKE_TIMEOUT_MS = 10_000;

    static final int A_SYNC = 0x434e5953;
    static final int A_CNXN = 0x4e584e43;
    static final int A_AUTH = 0x48545541;
    static final int A_OPEN = 0x4e45504f;
    static final int A_OKAY = 0x59414b4f;
    static final int A_CLSE = 0x45534c43;
    static final int A_WRTE = 0x45545257;
    static final int A_STLS = 0x534c5453;

    static final int A_VERSION = 0x01000000;
    static final int MAX_PAYLOAD = 256 * 1024;

    static final int AUTH_TOKEN = 1;
    static final int AUTH_SIGNATURE = 2;
    static final int AUTH_RSAPUBLICKEY = 3;

    private static final String PUBKEY_NAME = "rebutton@androidtv";

    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private int remoteMaxData = 4096;
    private String deviceBanner = "";
    private int nextLocalId = 1;
    private volatile boolean closed;

    private AdbConnection(Socket socket) throws IOException {
        this.socket = socket;
        this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        this.out = socket.getOutputStream();
    }

    // ------------------------------------------------------------------ connect / auth

    public static AdbConnection connect(String host, int port, AdbKey key, int authTimeoutMs) throws AdbException {
        return connect(host, port, key, authTimeoutMs, null);
    }

    /**
     * Opens a TCP connection and authenticates.
     *
     * @param authTimeoutMs how long to wait for the user to press "Allow" once the public key was sent
     * @param listener optional, told when the "Allow" prompt is expected on screen
     * @throws AdbException with kind CONNECTION_REFUSED (network debugging off), AUTH_TIMEOUT,
     *     AUTH_REJECTED, TLS_REQUIRED, PROTOCOL or IO
     */
    public static AdbConnection connect(String host, int port, AdbKey key, int authTimeoutMs, AuthListener listener)
            throws AdbException {
        return connect(host, port, key, authTimeoutMs, listener, null);
    }

    /**
     * Lets another thread abort {@link #connect} (e.g. while waiting for "Allow") or a running
     * command, by closing the socket. The blocked call then fails with an {@link AdbException}.
     */
    public static final class Canceller {
        private Socket socket;
        private boolean cancelled;

        public synchronized void cancel() {
            cancelled = true;
            if (socket != null) closeQuietly(socket);
        }

        public synchronized boolean isCancelled() {
            return cancelled;
        }

        synchronized void attach(Socket s) {
            socket = s;
            if (cancelled) closeQuietly(s);
        }
    }

    /** As {@link #connect(String, int, AdbKey, int, AuthListener)}, abortable through {@code canceller}. */
    public static AdbConnection connect(String host, int port, AdbKey key, int authTimeoutMs, AuthListener listener,
            Canceller canceller) throws AdbException {
        Socket s = new Socket();
        if (canceller != null) canceller.attach(s);
        try {
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
        } catch (ConnectException e) {
            closeQuietly(s);
            throw new AdbException(AdbException.Kind.CONNECTION_REFUSED,
                    "Connection refused by " + host + ":" + port + " (network debugging off?)", e);
        } catch (SocketTimeoutException | NoRouteToHostException | UnknownHostException e) {
            closeQuietly(s);
            throw new AdbException(AdbException.Kind.IO, "Cannot reach " + host + ":" + port + ": " + e, e);
        } catch (IOException e) {
            closeQuietly(s);
            throw new AdbException(AdbException.Kind.IO, "Connect failed: " + e, e);
        }
        AdbConnection c = null;
        try {
            c = new AdbConnection(s);
            c.handshake(key, authTimeoutMs, listener);
            return c;
        } catch (AdbException e) {
            closeQuietly(s);
            throw e;
        } catch (IOException e) {
            closeQuietly(s);
            throw new AdbException(AdbException.Kind.IO, "Handshake failed: " + e, e);
        }
    }

    private void handshake(AdbKey key, int authTimeoutMs, AuthListener listener) throws IOException {
        send(A_CNXN, A_VERSION, MAX_PAYLOAD, "host::\0".getBytes(StandardCharsets.UTF_8));
        boolean signatureSent = false;
        boolean publicKeySent = false;
        socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
        while (true) {
            Packet p;
            try {
                p = readPacket();
            } catch (SocketTimeoutException e) {
                if (publicKeySent) {
                    throw new AdbException(AdbException.Kind.AUTH_TIMEOUT,
                            "User did not allow debugging within " + authTimeoutMs + " ms");
                }
                throw new AdbException(AdbException.Kind.PROTOCOL, "No answer from adbd during handshake", e);
            } catch (EOFException e) {
                if (publicKeySent || signatureSent) {
                    throw new AdbException(AdbException.Kind.AUTH_REJECTED,
                            "Device closed the connection during authentication", e);
                }
                throw new AdbException(AdbException.Kind.PROTOCOL, "Device closed the connection", e);
            }
            switch (p.command) {
                case A_CNXN:
                    remoteMaxData = Math.max(256, Math.min(p.arg1, MAX_PAYLOAD));
                    deviceBanner = new String(p.payload, StandardCharsets.UTF_8).replace("\0", "");
                    socket.setSoTimeout(0);
                    return;
                case A_STLS:
                    throw new AdbException(AdbException.Kind.TLS_REQUIRED,
                            "Device requires TLS (Wireless debugging); only legacy network debugging is supported");
                case A_AUTH:
                    if (p.arg0 != AUTH_TOKEN) {
                        throw new AdbException(AdbException.Kind.PROTOCOL, "Unexpected AUTH type " + p.arg0);
                    }
                    if (!signatureSent) {
                        send(A_AUTH, AUTH_SIGNATURE, 0, key.sign(p.payload));
                        signatureSent = true;
                    } else if (!publicKeySent) {
                        byte[] pub = (key.getAdbPublicKey(PUBKEY_NAME) + "\0").getBytes(StandardCharsets.UTF_8);
                        send(A_AUTH, AUTH_RSAPUBLICKEY, 0, pub);
                        publicKeySent = true;
                        socket.setSoTimeout(Math.max(1, authTimeoutMs));
                        if (listener != null) {
                            try {
                                listener.onWaitingForUserAllow();
                            } catch (RuntimeException ignored) {
                                // listener problems must not break the protocol
                            }
                        }
                    } else {
                        // adbd may resend a token; keep waiting for the user.
                    }
                    break;
                default:
                    // ignore anything else until connected
                    break;
            }
        }
    }

    // ------------------------------------------------------------------ commands

    /** Runs {@code shell:<command>} and returns stdout+stderr, waiting up to 60 s. */
    public String shell(String command) throws AdbException {
        return shell(command, DEFAULT_COMMAND_TIMEOUT_MS);
    }

    /** Runs {@code shell:<command>} and returns its output (legacy shell: stdout and stderr merged). */
    public synchronized String shell(String command, int timeoutMs) throws AdbException {
        byte[] data = openAndRead("shell:" + command, timeoutMs);
        return new String(data, StandardCharsets.UTF_8);
    }

    /** Opens an arbitrary adb service (e.g. "shell:ls") and collects everything it writes until it closes. */
    public synchronized byte[] openAndRead(String service, int timeoutMs) throws AdbException {
        ensureOpen();
        int localId = nextLocalId++;
        int remoteId = 0;
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + timeoutMs;
        try {
            send(A_OPEN, localId, 0, (service + "\0").getBytes(StandardCharsets.UTF_8));
            while (true) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) throw new SocketTimeoutException();
                socket.setSoTimeout((int) Math.max(1, left));
                Packet p = readPacket();
                if (p.arg1 != localId && p.command != A_CNXN) {
                    continue; // packet for another (stale) stream
                }
                switch (p.command) {
                    case A_OKAY:
                        remoteId = p.arg0;
                        break;
                    case A_WRTE:
                        remoteId = p.arg0;
                        result.write(p.payload, 0, p.payload.length);
                        send(A_OKAY, localId, remoteId, null);
                        break;
                    case A_CLSE:
                        if (remoteId == 0 && p.arg0 == 0) {
                            throw new AdbException(AdbException.Kind.OPEN_FAILED, "Device refused to open " + service);
                        }
                        send(A_CLSE, localId, p.arg0, null);
                        return result.toByteArray();
                    default:
                        break;
                }
            }
        } catch (SocketTimeoutException e) {
            // abandon the stream; tell the device to close it
            try {
                if (remoteId != 0) send(A_CLSE, localId, remoteId, null);
            } catch (IOException ignored) {
                // nothing to do
            }
            throw new AdbException(AdbException.Kind.TIMEOUT, "Command timed out after " + timeoutMs + " ms: " + service, e);
        } catch (AdbException e) {
            throw e;
        } catch (IOException e) {
            closeQuietly(socket);
            closed = true;
            throw new AdbException(AdbException.Kind.IO, "Connection lost: " + e, e);
        }
    }

    /** Banner sent by the device in its CNXN, e.g. "device::ro.product.name=...;". */
    public String getDeviceBanner() {
        return deviceBanner;
    }

    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        closed = true;
        closeQuietly(socket);
    }

    // ------------------------------------------------------------------ wire format

    private void ensureOpen() throws AdbException {
        if (closed || socket.isClosed()) throw new AdbException(AdbException.Kind.IO, "Connection is closed");
    }

    static final class Packet {
        int command, arg0, arg1;
        byte[] payload;
    }

    /** Serializes a packet: 24-byte little-endian header (cmd, arg0, arg1, len, checksum, magic) + payload. */
    static byte[] encode(int command, int arg0, int arg1, byte[] payload) {
        int len = payload == null ? 0 : payload.length;
        ByteBuffer bb = ByteBuffer.allocate(24 + len).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(command).putInt(arg0).putInt(arg1).putInt(len).putInt(checksum(payload)).putInt(~command);
        if (len > 0) bb.put(payload);
        return bb.array();
    }

    static int checksum(byte[] payload) {
        int sum = 0;
        if (payload != null) {
            for (byte b : payload) sum += b & 0xff;
        }
        return sum;
    }

    private void send(int command, int arg0, int arg1, byte[] payload) throws IOException {
        if (payload != null && payload.length > remoteMaxData && command == A_WRTE) {
            throw new IOException("payload larger than device maxdata");
        }
        out.write(encode(command, arg0, arg1, payload));
        out.flush();
    }

    private Packet readPacket() throws IOException {
        byte[] hdr = new byte[24];
        in.readFully(hdr);
        ByteBuffer bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
        Packet p = new Packet();
        p.command = bb.getInt();
        p.arg0 = bb.getInt();
        p.arg1 = bb.getInt();
        int len = bb.getInt();
        bb.getInt(); // checksum: not verified (newer adbd sends 0)
        int magic = bb.getInt();
        if (magic != ~p.command) {
            throw new AdbException(AdbException.Kind.PROTOCOL, String.format("Bad packet magic %08x for %08x", magic, p.command));
        }
        if (len < 0 || len > 16 * 1024 * 1024) {
            throw new AdbException(AdbException.Kind.PROTOCOL, "Bad payload length " + len);
        }
        p.payload = new byte[len];
        in.readFully(p.payload);
        return p;
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // nothing to do
        }
    }
}
