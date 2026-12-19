package health.selam.hms.identity.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TotpTest {

    /** The RFC 6238 appendix B seed, "12345678901234567890" in ASCII. */
    private static final String RFC_SECRET =
            Totp.base32Encode("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    @Test
    @DisplayName("Matches the RFC 6238 SHA1 test vectors, truncated to six digits")
    void rfcVectors() {
        // RFC values are eight digits; authenticator apps show the last six.
        assertThat(Totp.codeAt(RFC_SECRET, Totp.stepAt(Instant.ofEpochSecond(59)))).isEqualTo("287082");
        assertThat(Totp.codeAt(RFC_SECRET, Totp.stepAt(Instant.ofEpochSecond(1111111109)))).isEqualTo("081804");
        assertThat(Totp.codeAt(RFC_SECRET, Totp.stepAt(Instant.ofEpochSecond(2000000000)))).isEqualTo("279037");
    }

    @Test
    @DisplayName("Accepts one step of clock drift either side and nothing further")
    void driftWindow() {
        Instant now = Instant.ofEpochSecond(1_700_000_000L);
        long step = Totp.stepAt(now);
        assertThat(Totp.verify(RFC_SECRET, Totp.codeAt(RFC_SECRET, step - 1), now)).hasValue(step - 1);
        assertThat(Totp.verify(RFC_SECRET, Totp.codeAt(RFC_SECRET, step + 1), now)).hasValue(step + 1);
        assertThat(Totp.verify(RFC_SECRET, Totp.codeAt(RFC_SECRET, step - 3), now)).isEmpty();
    }

    @Test
    @DisplayName("Rejects anything that is not six digits")
    void malformed() {
        Instant now = Instant.now();
        assertThat(Totp.verify(RFC_SECRET, null, now)).isEmpty();
        assertThat(Totp.verify(RFC_SECRET, "12345", now)).isEmpty();
        assertThat(Totp.verify(RFC_SECRET, "abcdef", now)).isEmpty();
    }

    @Test
    @DisplayName("Base32 round trips and a new secret is 160 bits")
    void base32() {
        String secret = Totp.newSecret(new SecureRandom());
        assertThat(secret).hasSize(32).matches("[A-Z2-7]+");
        assertThat(Totp.base32Decode(secret)).hasSize(20);
        assertThat(Totp.base32Decode(RFC_SECRET)).isEqualTo("12345678901234567890".getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    @DisplayName("The otpauth URI carries the parameters authenticator apps read")
    void uri() {
        assertThat(Totp.otpAuthUri("Selam HMS ADDIS", "abebe", "ABC"))
                .isEqualTo("otpauth://totp/Selam%20HMS%20ADDIS:abebe?secret=ABC&issuer=Selam%20HMS%20ADDIS"
                        + "&algorithm=SHA1&digits=6&period=30");
    }
}
