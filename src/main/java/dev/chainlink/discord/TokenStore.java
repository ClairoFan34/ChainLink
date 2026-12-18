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
 * {@value #TARGET_PREFIX}...). Elsewhere nothing is saved yet, so the player approves once per game launch.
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

    public TokenStore(long applicationId) {
        this.target = TARGET_PREFIX + applicationId;
    }

    public static boolean supported() {
        return Platform.isWindows();
    }

    public Optional<String> load() {
        if (!supported()) return Optional.empty();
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
            LOG.warn("Couldn't read the saved Discord sign-in ({})", t.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    public boolean save(String token) {
        if (!supported() || token == null || token.isEmpty()) return false;
        byte[] bytes = token.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BLOB) return false;
        Memory blob = new Memory(bytes.length);
        try {
            blob.write(0, bytes, 0, bytes.length);
            Credential c = new Credential();
            c.Type = CRED_TYPE_GENERIC;
            c.TargetName = new WString(target);
            c.Comment = new WString("Chain Link (Minecraft mod): Discord sign-in");
            c.CredentialBlobSize = bytes.length;
            c.CredentialBlob = blob;
            c.Persist = CRED_PERSIST_LOCAL_MACHINE;
            c.UserName = new WString("Chain Link");
            c.write();
            boolean ok = CredApi.INSTANCE.CredWriteW(c, 0);
            if (!ok) LOG.warn("Couldn't save the Discord sign-in to Windows Credential Manager (error {})", Native.getLastError());
            return ok;
        } catch (Throwable t) {
            LOG.warn("Couldn't save the Discord sign-in ({})", t.getClass().getSimpleName());
            return false;
        } finally {
            blob.clear();
            Arrays.fill(bytes, (byte) 0);
        }
    }

    public void delete() {
        if (!supported()) return;
        try {
            CredApi.INSTANCE.CredDeleteW(new WString(target), CRED_TYPE_GENERIC, 0);
        } catch (Throwable t) {
            LOG.warn("Couldn't remove the saved Discord sign-in ({})", t.getClass().getSimpleName());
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
}
