package health.selam.hms.common.audit;

import static org.assertj.core.api.Assertions.assertThat;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.tenant.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.http.HttpStatus;

class AuditAspectTest {

    record Registration(String firstName, String lastName, String phone) {}

    record Created(UUID id, String fullName) {}

    @Test
    void anIdentifierArgumentNamesTheResource() {
        UUID id = UUID.randomUUID();
        assertThat(AuditAspect.resourceId(new Object[] {id, "x"})).isEqualTo(id.toString());
        assertThat(AuditAspect.resourceId(new Object[] {42L})).isEqualTo("42");
    }

    @Test
    void aRequestBodyIsNeverCopiedIntoTheTrail() {
        Object[] args = {new Registration("Abebe", "Kebede", "0911000000")};
        assertThat(AuditAspect.resourceId(args)).isNull();
        assertThat(AuditAspect.resourceId(new Object[] {"Abebe Kebede"})).isNull();
        assertThat(AuditAspect.resourceId(new Object[0])).isNull();
    }

    @Test
    void aCreateIsNamedByWhatItCreated() {
        UUID id = UUID.randomUUID();
        assertThat(AuditAspect.idOf(new Created(id, "Abebe Kebede"))).isEqualTo(id.toString());
        assertThat(AuditAspect.idOf(new Registration("a", "b", "c"))).isNull();
        assertThat(AuditAspect.idOf(null)).isNull();
    }

    /** A service whose calls are audited, to drive the aspect through a real proxy. */
    public static class Records {
        @Audited(action = "RECORD_READ", resourceType = "record")
        public Created read(UUID id, String mode) {
            return switch (mode) {
                case "denied" -> throw new AccessDeniedDomainException("Not yours.");
                case "same-person" -> throw new DomainException("SAME_PERSON", "Someone else must.", HttpStatus.FORBIDDEN);
                case "conflict" -> throw new ConflictException("ALREADY", "Already done.");
                default -> new Created(id, "Abebe Kebede");
            };
        }
    }

    final List<AuditEvent> written = new ArrayList<>();

    Records audited(AuditSink sink) {
        AspectJProxyFactory factory = new AspectJProxyFactory(new Records());
        factory.setProxyTargetClass(true);
        factory.addAspect(new AuditAspect(sink, "test-service"));
        return factory.getProxy();
    }

    void signIn(UUID user, UUID org) {
        TenantContext.set(new TenantContext.Principal(user, org, null, Set.of(), Set.of("DOCTOR"), false));
    }

    @AfterEach
    void signOut() {
        TenantContext.clear();
    }

    @Test
    void everyAttemptIsWrittenWithWhatHappened() {
        UUID user = UUID.randomUUID();
        UUID org = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        signIn(user, org);
        Records records = audited(written::add);

        records.read(id, "ok");
        assertThatThrownBy(() -> records.read(id, "denied")).isInstanceOf(AccessDeniedDomainException.class);
        assertThatThrownBy(() -> records.read(id, "same-person")).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> records.read(id, "conflict")).isInstanceOf(ConflictException.class);

        assertThat(written).extracting(AuditEvent::outcome)
                .containsExactly(AuditEvent.SUCCEEDED, AuditEvent.DENIED, AuditEvent.DENIED, AuditEvent.FAILED);
        assertThat(written).allSatisfy(e -> {
            assertThat(e.resourceId()).isEqualTo(id.toString());
            assertThat(e.userId()).isEqualTo(user);
            assertThat(e.organizationId()).isEqualTo(org);
            assertThat(e.sourceApplication()).isEqualTo("test-service");
        });
    }

    @Test
    void aFailedAuditWriteNeverHidesTheOriginalErrorButStopsASuccessfulRead() {
        signIn(UUID.randomUUID(), UUID.randomUUID());
        Records records = audited(event -> {
            throw new IllegalStateException("database unreachable");
        });

        assertThatThrownBy(() -> records.read(UUID.randomUUID(), "denied"))
                .isInstanceOf(AccessDeniedDomainException.class)
                .satisfies(e -> assertThat(e.getSuppressed()).hasSize(1));
        // An access that cannot be audited is not completed.
        assertThatThrownBy(() -> records.read(UUID.randomUUID(), "ok"))
                .isInstanceOf(IllegalStateException.class);
    }
}
