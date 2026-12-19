package health.selam.hms.common.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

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
}
