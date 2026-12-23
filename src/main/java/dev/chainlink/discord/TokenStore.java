package dev.chainlink.discord;

import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/**
 * Keeps the Discord refresh token in the operating system's password store, never in Chain Link's config
 * folder or any file of ours. On Windows that is Credential Manager ("Windows Credentials", entry
 * {@value #TARGET_PREFIX}...); on macOS it is the login Keychain (a "Chain Link" password item for that
 * service). Elsewhere nothing is saved, so the player approves once per game launch.
 *
 * <p>The token is never logged. Failures are logged without their content and treated as "no saved sign-in".
 */
public final class TokenStore {
    private static final Logger LOG = LoggerFactory.getLogger("chainlink/discord");
    static final String TARGET_PREFIX = "ChainLink/Discord/";
    private static final int CRED_TYPE_GENERIC = 1;
    private static final int CRED_PERSIST_LOCAL_MACHINE = 2;
    private static final int MAX_BLOB = 2560;

    private final String target;
    private final String comment;

    public TokenStore(long applicationId) {
        this(TARGET_PREFIX + applicationId, "Chain Link (Minecraft mod): Discord sign-in");
    }

    private TokenStore(String target, String comment) {
        this.target = target;
        this.comment = comment;
    }

    /** Where the Discord channel webhook (for posting the join link) is kept. */
    public static TokenStore webhook() {
        return new TokenStore("ChainLink/Webhook", "Chain Link (Minecraft mod): Discord channel webhook");
    }

    /** The Google sign-in for keeping worlds in Drive. */
    public static TokenStore google() {
        return new TokenStore("ChainLink/Google", "Chain Link (Minecraft mod): Google sign-in");
    }

    public static boolean supported() {
        return Platform.isWindows() || Platform.isMac();
    }

    public Optional<String> load() {
        if (!supported()) return Optional.empty();
        if (Platform.isMac()) return Keychain.load(target);
        try {
            PointerByReference out = new PointerByReference();
            if (!CredApi.INSTANCE.CredReadW(new WString(target), CRED_TYPE_GENERIC, 0, out)) return Optional.empty();
            Pointer p = out.getValue();
            try {
                Credential c = Structure.newInstance(Credential.class, p);
                c.read();
                if (c.CredentialBlob == null || c.CredentialBlobSize <= 0 || c.CredentialBlobSize > MAX_BLOB) {
                    return Optional.empty();
                }
                byte[] bytes = c.CredentialBlob.getByteArray(0, c.CredentialBlobSize);
                String token = new String(bytes, StandardCharsets.UTF_8);
                Arrays.fill(bytes, (byte) 0);
                return token.isBlank() ? Optional.empty() : Optional.of(token);
            } finally {
                CredApi.INSTANCE.CredFree(p);
            }
        } catch (Throwable t) {
            LOG.warn("Couldn't read a saved sign-in ({})", t.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    public boolean save(String token) {
        if (!supported() || token == null || token.isEmpty()) return false;
        byte[] bytes = token.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BLOB) return false;
        if (Platform.isMac()) {
            try {
                return Keychain.save(target, bytes);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }
        Memory blob = new Memory(bytes.length);
        try {
            blob.write(0, bytes, 0, bytes.length);
            Credential c = new Credential();
            c.Type = CRED_TYPE_GENERIC;
            c.TargetName = new WString(target);
            c.Comment = new WString(comment);
            c.CredentialBlobSize = bytes.length;
            c.CredentialBlob = blob;
            c.Persist = CRED_PERSIST_LOCAL_MACHINE;
            c.UserName = new WString("Chain Link");
            c.write();
            boolean ok = CredApi.INSTANCE.CredWriteW(c, 0);
            if (!ok) LOG.warn("Couldn't save a sign-in to Windows Credential Manager (error {})", Native.getLastError());
            return ok;
        } catch (Throwable t) {
            LOG.warn("Couldn't save a sign-in ({})", t.getClass().getSimpleName());
            return false;
        } finally {
            blob.clear();
            Arrays.fill(bytes, (byte) 0);
        }
    }

    public void delete() {
        if (!supported()) return;
        if (Platform.isMac()) {
            Keychain.delete(target);
            return;
        }
        try {
            CredApi.INSTANCE.CredDeleteW(new WString(target), CRED_TYPE_GENERIC, 0);
        } catch (Throwable t) {
            LOG.warn("Couldn't remove a saved sign-in ({})", t.getClass().getSimpleName());
        }
    }

    // ---- Win32: wincred.h, CREDENTIALW ----

    @Structure.FieldOrder({"Flags", "Type", "TargetName", "Comment", "LastWrittenLow", "LastWrittenHigh",
            "CredentialBlobSize", "CredentialBlob", "Persist", "AttributeCount", "Attributes", "TargetAlias", "UserName"})
    public static class Credential extends Structure {
        public int Flags;
        public int Type;
        public WString TargetName;
        public WString Comment;
        public int LastWrittenLow;
        public int LastWrittenHigh;
        public int CredentialBlobSize;
        public Pointer CredentialBlob;
        public int Persist;
        public int AttributeCount;
        public Pointer Attributes;
        public WString TargetAlias;
        public WString UserName;

        public Credential() {}

        public Credential(Pointer p) {
            super(p);
        }
    }

    interface CredApi extends Library {
        CredApi INSTANCE = Native.load("Advapi32", CredApi.class);

        boolean CredReadW(WString targetName, int type, int flags, PointerByReference credential);
        boolean CredWriteW(Credential credential, int flags);
        boolean CredDeleteW(WString targetName, int type, int flags);
        void CredFree(Pointer buffer);
    }

    // ---- macOS: Security framework, generic password items in the default (login) keychain ----

    static final class Keychain {
        private static final int ERR_NOT_FOUND = -25300;
        private static final byte[] ACCOUNT = "Chain Link".getBytes(StandardCharsets.UTF_8);

        private Keychain() {}

        interface Security extends Library {
            Security INSTANCE = Native.load("Security", Security.class);

            int SecKeychainFindGenericPassword(Pointer keychain, int serviceLen, byte[] service, int accountLen,
                                               byte[] account, com.sun.jna.ptr.IntByReference passwordLen,
                                               PointerByReference passwordData, PointerByReference item);
            int SecKeychainAddGenericPassword(Pointer keychain, int serviceLen, byte[] service, int accountLen,
                                              byte[] account, int passwordLen, Pointer passwordData, PointerByReference item);
            int SecKeychainItemModifyAttributesAndData(Pointer item, Pointer attrList, int length, Pointer data);
            int SecKeychainItemDelete(Pointer item);
            int SecKeychainItemFreeContent(Pointer attrList, Pointer data);
        }

        interface CoreFoundation extends Library {
            CoreFoundation INSTANCE = Native.load("CoreFoundation", CoreFoundation.class);

            void CFRelease(Pointer ref);
        }

        private static byte[] service(String target) {
            return target.getBytes(StandardCharsets.UTF_8);
        }

        /** Finds the item. Returns the item ref (caller releases) or null; fills data when asked. */
        private static Pointer find(String target, com.sun.jna.ptr.IntByReference len, PointerByReference data) {
            byte[] svc = service(target);
            PointerByReference item = new PointerByReference();
            int status = Security.INSTANCE.SecKeychainFindGenericPassword(null, svc.length, svc, ACCOUNT.length, ACCOUNT,
                    len, data, item);
            if (status == ERR_NOT_FOUND) return null;
            if (status != 0) {
                LOG.warn("Couldn't read the Keychain (status {})", status);
                return null;
            }
            return item.getValue();
        }

        static Optional<String> load(String target) {
            try {
                com.sun.jna.ptr.IntByReference len = new com.sun.jna.ptr.IntByReference();
                PointerByReference data = new PointerByReference();
                Pointer item = find(target, len, data);
                if (item == null) return Optional.empty();
                try {
                    Pointer p = data.getValue();
                    int n = len.getValue();
                    if (p == null || n <= 0 || n > MAX_BLOB) return Optional.empty();
                    byte[] bytes = p.getByteArray(0, n);
                    String token = new String(bytes, StandardCharsets.UTF_8);
                    Arrays.fill(bytes, (byte) 0);
                    return token.isBlank() ? Optional.empty() : Optional.of(token);
                } finally {
                    if (data.getValue() != null) Security.INSTANCE.SecKeychainItemFreeContent(null, data.getValue());
                    CoreFoundation.INSTANCE.CFRelease(item);
                }
            } catch (Throwable t) {
                LOG.warn("Couldn't read a saved sign-in ({})", t.getClass().getSimpleName());
                return Optional.empty();
            }
        }

        static boolean save(String target, byte[] bytes) {
            Memory blob = new Memory(bytes.length);
            try {
                blob.write(0, bytes, 0, bytes.length);
                Pointer item = find(target, null, null);
                int status;
                if (item != null) {
                    try {
                        status = Security.INSTANCE.SecKeychainItemModifyAttributesAndData(item, null, bytes.length, blob);
                    } finally {
                        CoreFoundation.INSTANCE.CFRelease(item);
                    }
                } else {
                    byte[] svc = service(target);
                    status = Security.INSTANCE.SecKeychainAddGenericPassword(null, svc.length, svc, ACCOUNT.length, ACCOUNT,
                            bytes.length, blob, null);
                }
                if (status != 0) LOG.warn("Couldn't save a sign-in to the Keychain (status {})", status);
                return status == 0;
            } catch (Throwable t) {
                LOG.warn("Couldn't save a sign-in ({})", t.getClass().getSimpleName());
                return false;
            } finally {
                blob.clear();
            }
        }

        static void delete(String target) {
            try {
                Pointer item = find(target, null, null);
                if (item == null) return;
                try {
                    Security.INSTANCE.SecKeychainItemDelete(item);
                } finally {
                    CoreFoundation.INSTANCE.CFRelease(item);
                }
            } catch (Throwable t) {
                LOG.warn("Couldn't remove a saved sign-in ({})", t.getClass().getSimpleName());
            }
        }
    }
}
