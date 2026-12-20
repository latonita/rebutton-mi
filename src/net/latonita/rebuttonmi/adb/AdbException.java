package net.latonita.rebuttonmi.adb;

import java.io.IOException;

/** Error raised by the adb client. {@link #getKind()} tells the caller what went wrong. */
public class AdbException extends IOException {

    public enum Kind {
        /** TCP connect failed: nothing listens on the port (network debugging is off). */
        CONNECTION_REFUSED,
        /** Public key was sent but the user did not press "Allow" within the timeout. */
        AUTH_TIMEOUT,
        /** The device closed the connection during authentication (prompt denied or dismissed). */
        AUTH_REJECTED,
        /** The device wants TLS ("Wireless debugging", Android 11+ pairing mode); not supported. */
        TLS_REQUIRED,
        /** Device sent something this client does not understand. */
        PROTOCOL,
        /** A shell command or stream did not finish in time. */
        TIMEOUT,
        /** The device refused to open a stream (service unknown or failed). */
        OPEN_FAILED,
        /** Any other I/O failure (network dropped, host unreachable, key file unreadable...). */
        IO
    }

    private static final long serialVersionUID = 1L;

    private final Kind kind;

    public AdbException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public AdbException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }

    @Override
    public String getMessage() {
        return kind + ": " + super.getMessage();
    }
}
