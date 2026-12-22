package dev.chainlink.core.social;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * One side's throwaway keys for handing over a join address in public. The host has one pair for each time the
 * world opens, and a friend makes a new pair for each press of Join. Only those two games can read what is sealed
 * between them (X25519 key agreement, then AES-GCM). Keys live in memory only.
 */
public final class JoinKeys {
    /** Length of a public key as text. */
    static final int KEY_CHARS = 43;
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{" + KEY_CHARS + "}");
    /** What Java's X.509 form of an X25519 public key puts before the 32 raw bytes. */
    private static final byte[] X509_HEADER = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e, 0x03, 0x21, 0x00};
    static final int MAC_BYTES = 12;

    private final KeyPair pair;
    private final String publicKey;

    public JoinKeys() {
        try {
            pair = KeyPairGenerator.getInstance("X25519").generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e); // part of every Java 21
        }
        byte[] encoded = pair.getPublic().getEncoded();
        publicKey = text(Arrays.copyOfRange(encoded, X509_HEADER.length, encoded.length));
    }

    public String publicKey() {
        return publicKey;
    }

    static boolean isKey(String text) {
        return text != null && KEY.matcher(text).matches();
    }

    /**
     * Host side: seals a message for the friend with this public key. Seal only one message per friend key, since
     * the key and nonce are the same each time.
     */
    Optional<String> seal(String guestKey, String message) {
        try {
            return Optional.of(text(cipher(Cipher.ENCRYPT_MODE, guestKey, publicKey, guestKey)
                    .doFinal(message.getBytes(StandardCharsets.UTF_8))));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return Optional.empty(); // not a usable key
        }
    }

    /** Friend side: reads a message the host sealed for us. Empty when it was for someone else or was changed. */
    Optional<String> open(String hostKey, String sealed) {
        try {
            byte[] plain = cipher(Cipher.DECRYPT_MODE, hostKey, hostKey, publicKey).doFinal(Base64.getUrlDecoder().decode(sealed));
            return Optional.of(new String(plain, StandardCharsets.UTF_8));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private Cipher cipher(int mode, String otherKey, String hostKey, String guestKey) throws GeneralSecurityException {
        byte[] raw = Base64.getUrlDecoder().decode(otherKey);
        byte[] encoded = Arrays.copyOf(X509_HEADER, X509_HEADER.length + raw.length);
        System.arraycopy(raw, 0, encoded, X509_HEADER.length, raw.length);
        PublicKey other = KeyFactory.getInstance("X25519").generatePublic(new X509EncodedKeySpec(encoded));
        KeyAgreement agreement = KeyAgreement.getInstance("X25519");
        agreement.init(pair.getPrivate());
        agreement.doPhase(other, true);
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        sha.update(agreement.generateSecret());
        byte[] key = sha.digest(("chainlink-join-1|" + hostKey + "|" + guestKey).getBytes(StandardCharsets.US_ASCII));
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(MAC_BYTES * 8, new byte[12]));
        return cipher;
    }

    private static String text(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
