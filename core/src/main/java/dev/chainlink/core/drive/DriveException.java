package dev.chainlink.core.drive;

import java.io.IOException;

/** Something went wrong with Google, in a way the player can be told about. Never contains tokens. */
public final class DriveException extends IOException {
    public enum Kind {
        /** No connection to Google, or Google has trouble. Trying again later may work. */
        OFFLINE,
        /** The sign-in ended or was never finished. */
        SIGNED_OUT,
        /** Signed in without ticking the box that lets Chain Link use Drive. */
        NOT_ALLOWED,
        /** The Google account has no space left. */
        FULL,
        /** The file isn't in this Google account, or was deleted. */
        MISSING,
        OTHER
    }

    private final Kind kind;

    public DriveException(Kind kind, String detail) {
        super(kind + ": " + detail);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
