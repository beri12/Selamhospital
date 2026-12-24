package health.selam.hms.identity.service;

import health.selam.hms.common.error.DomainException;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Length over composition rules, as current guidance recommends: at least
 * twelve characters, not the username, not a well known password, and not one
 * character repeated.
 */
@Component
public class PasswordPolicy {

    public static final int MIN_LENGTH = 12;
    public static final int MAX_LENGTH = 128;

    private static final Set<String> COMMON = Set.of(
            "password1234", "password12345", "123456789012", "qwertyuiopas", "selamhospital",
            "selam1234567", "hospital1234", "welcome12345", "changeme1234", "adminadmin12",
            "letmein12345", "iloveyou1234", "abcdefghijkl", "111111111111", "000000000000");

    private static final String TEMPORARY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";

    private final SecureRandom random = new SecureRandom();

    public void check(String password, String username) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw weak("Use at least " + MIN_LENGTH + " characters. A short sentence is easy to remember.");
        }
        if (password.length() > MAX_LENGTH) {
            throw weak("Use at most " + MAX_LENGTH + " characters.");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (username != null && !username.isBlank() && lower.contains(username.toLowerCase(Locale.ROOT))) {
            throw weak("The password must not contain the username.");
        }
        if (COMMON.contains(lower)) {
            throw weak("That password is too common. Choose another.");
        }
        if (password.chars().distinct().count() < 4) {
            throw weak("Use more than three different characters.");
        }
    }

    /** A temporary password issued by an administrator. It must be changed at the next sign-in. */
    public String generateTemporary() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 16; i++) {
            sb.append(TEMPORARY_ALPHABET.charAt(random.nextInt(TEMPORARY_ALPHABET.length())));
        }
        return sb.toString();
    }

    private static DomainException weak(String message) {
        return new DomainException("WEAK_PASSWORD", message, HttpStatus.BAD_REQUEST);
    }
}
