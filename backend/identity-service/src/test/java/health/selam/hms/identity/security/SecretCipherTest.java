package health.selam.hms.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SecretCipherTest {

    private static byte[] key() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return k;
    }

    @Test
    @DisplayName("Encrypts and decrypts, with a fresh nonce every time")
    void roundTrip() {
        SecretCipher cipher = new SecretCipher(key());
        String a = cipher.encrypt("JBSWY3DPEHPK3PXP");
        String b = cipher.encrypt("JBSWY3DPEHPK3PXP");
        assertThat(a).isNotEqualTo(b).doesNotContain("JBSWY3DPEHPK3PXP");
        assertThat(cipher.decrypt(a)).isEqualTo("JBSWY3DPEHPK3PXP");
    }

    @Test
    @DisplayName("A tampered ciphertext or the wrong key is refused, not decrypted to garbage")
    void tamperDetected() {
        SecretCipher cipher = new SecretCipher(key());
        byte[] raw = Base64.getDecoder().decode(cipher.encrypt("secret"));
        raw[raw.length - 1] ^= 1;
        assertThatThrownBy(() -> cipher.decrypt(Base64.getEncoder().encodeToString(raw)))
                .isInstanceOf(IllegalStateException.class);
        String other = new SecretCipher(key()).encrypt("secret");
        assertThatThrownBy(() -> cipher.decrypt(other)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Only a 256 bit key is accepted")
    void keyLength() {
        assertThatThrownBy(() -> new SecretCipher(new byte[16])).isInstanceOf(IllegalArgumentException.class);
    }
}
