package tv.gen.os.system;

import android.util.Base64;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Stores profile PINs as salted PBKDF2 hashes; the PIN itself is never written to disk. */
public final class PinVault {
    private static final int ROUNDS = 40_000;

    private PinVault() {}

    public static String seal(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return Base64.encodeToString(salt, Base64.NO_WRAP) + ":" + Base64.encodeToString(derive(pin, salt), Base64.NO_WRAP);
    }

    public static boolean verify(String pin, String sealed) {
        int at = sealed.indexOf(':');
        if (at < 0) return false;
        byte[] salt = Base64.decode(sealed.substring(0, at), Base64.NO_WRAP);
        byte[] expected = Base64.decode(sealed.substring(at + 1), Base64.NO_WRAP);
        return MessageDigest.isEqual(expected, derive(pin, salt));
    }

    private static byte[] derive(String pin, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, ROUNDS, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally {
            spec.clearPassword();
        }
    }
}
