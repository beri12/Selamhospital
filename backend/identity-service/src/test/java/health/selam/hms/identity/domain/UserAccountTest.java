package health.selam.hms.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import health.selam.hms.common.error.DomainException;
import health.selam.hms.identity.service.PasswordPolicy;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UserAccountTest {

    private UserAccount user() {
        return UserAccount.create(UUID.randomUUID(), UUID.randomUUID(), " Abebe.K ", "Abebe Kebede", null, null, "h");
    }

    @Test
    @DisplayName("Usernames are trimmed and compared in lower case")
    void normalisesUsername() {
        assertThat(user().getUsername()).isEqualTo("abebe.k");
    }

    @Test
    @DisplayName("The fifth failed attempt locks the account, and the lock expires")
    void lockout() {
        UserAccount u = user();
        Instant now = Instant.parse("2026-12-19T08:00:00Z");
        for (int i = 0; i < 4; i++) {
            assertThat(u.recordFailedAttempt(now, 5, Duration.ofMinutes(15))).isFalse();
        }
        assertThat(u.recordFailedAttempt(now, 5, Duration.ofMinutes(15))).isTrue();
        assertThat(u.signInBlocker(now.plusSeconds(60))).hasValue("ACCOUNT_LOCKED");
        assertThat(u.signInBlocker(now.plus(Duration.ofMinutes(16)))).isEmpty();
    }

    @Test
    @DisplayName("A suspended account cannot sign in even with no lock")
    void suspended() {
        UserAccount u = user();
        u.suspend(Instant.now());
        assertThat(u.signInBlocker(Instant.now())).hasValue("ACCOUNT_SUSPENDED");
        u.activate(Instant.now());
        assertThat(u.signInBlocker(Instant.now())).isEmpty();
    }

    @Test
    @DisplayName("The primary facility is the default; otherwise a stable choice among the assigned ones")
    void primaryFacility() {
        UserAccount u = user();
        UUID a = UUID.fromString("00000000-0000-0000-0000-00000000000a");
        UUID b = UUID.fromString("00000000-0000-0000-0000-00000000000b");
        u.replaceFacilities(Set.of(a, b), b);
        assertThat(u.primaryFacility()).hasValue(b);
        u.replaceFacilities(Set.of(a, b), null);
        assertThat(u.primaryFacility()).hasValue(a);
    }

    @Test
    @DisplayName("Password policy refuses short, common and username-bearing passwords")
    void passwordPolicy() {
        PasswordPolicy policy = new PasswordPolicy();
        policy.check("correct horse battery", "abebe");
        assertThat(attempt(policy, "short", "abebe")).isTrue();
        assertThat(attempt(policy, "Password1234", "abebe")).isTrue();
        assertThat(attempt(policy, "my-abebe-password", "abebe")).isTrue();
        assertThat(attempt(policy, "aaaaaaaaaaaaaaa", "abebe")).isTrue();
        String temporary = policy.generateTemporary();
        assertThat(temporary).hasSize(16);
        policy.check(temporary, "abebe");
    }

    private static boolean attempt(PasswordPolicy policy, String password, String username) {
        try {
            policy.check(password, username);
            return false;
        } catch (DomainException e) {
            return "WEAK_PASSWORD".equals(e.getCode());
        }
    }

    @Test
    @DisplayName("A hospital administrator ranks below an organisation administrator")
    void ranks() {
        assertThat(SystemRole.rankOf("HOSPITAL_ADMIN")).isLessThan(SystemRole.rankOf("ORG_ADMIN"));
        assertThat(SystemRole.rankOf("A_CUSTOM_ROLE")).isEqualTo(SystemRole.rankOf("DOCTOR"));
    }
}
