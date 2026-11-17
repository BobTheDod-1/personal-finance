package finance.core;

public interface PasswordHasher {
    record Digest(String salt, String hash) { }
    Digest hash(char[] password);
    boolean matches(char[] password, String salt, String expected);
}
