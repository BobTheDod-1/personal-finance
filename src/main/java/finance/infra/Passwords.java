package finance.infra;

import finance.core.PasswordHasher;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

public final class Passwords implements PasswordHasher {
    private static final int ITERATIONS = 120000;
    public Passwords() { }
    @Override public Digest hash(char[] password) {
        if (password == null || password.length < 8 || password.length > 128
                || new String(password).isBlank()) { throw new IllegalArgumentException("Пароль: от 8 до 128 символов"); }
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return new Digest(Base64.getEncoder().encodeToString(salt), derive(password, salt));
    }
    @Override public boolean matches(char[] password, String salt, String expected) {
        if (password == null || password.length > 128) { return false; }
        byte[] actual = Base64.getDecoder().decode(derive(password, Base64.getDecoder().decode(salt)));
        byte[] wanted = Base64.getDecoder().decode(expected);
        try { return MessageDigest.isEqual(actual, wanted); }
        finally { Arrays.fill(actual, (byte) 0); Arrays.fill(wanted, (byte) 0); }
    }
    private static String derive(char[] password, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 256);
        try {
            return Base64.getEncoder().encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded());
        } catch (GeneralSecurityException ex) { throw new IllegalStateException("PBKDF2 недоступен", ex); }
        finally { spec.clearPassword(); }
    }
}
