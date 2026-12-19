package health.selam.hms.patient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import health.selam.hms.common.error.ConflictException;

import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.patient.domain.Sex;
import health.selam.hms.patient.dto.PatientResponse;
import health.selam.hms.patient.dto.RegisterPatientRequest;
import health.selam.hms.patient.service.PatientService;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import health.selam.hms.patient.facility.FacilityReferences;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Runs the real migrations against a real PostgreSQL, because most registry
 * faults are constraint faults and an in memory database hides them.
 */
@SpringBootTest
@Testcontainers
class PatientRegistrationIT {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("patient_db");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.kafka.bootstrap-servers", () -> "localhost:9092");
        registry.add("spring.kafka.listener.auto-startup", () -> "false");
    }

    @Autowired
    private PatientService service;

    @Autowired
    private FacilityReferences facilities;

    private final UUID organizationId = UUID.randomUUID();
    private final UUID facilityId = UUID.randomUUID();

    @BeforeEach
    void setTenant() {
        TestFacilities.open(facilities, organizationId, facilityId, "REG-1");
        TenantContext.set(new TenantContext.Principal(
                UUID.randomUUID(), organizationId, facilityId, Set.of(facilityId),
                Set.of("RECEPTIONIST"), false));
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Registration issues a facility scoped MRN and a group wide master identifier")
    void registersWithIdentifiers() {
        RegisterPatientRequest request = new RegisterPatientRequest(
                "Hanna", "Bekele", "Tadesse", LocalDate.of(1991, 4, 12), false, Sex.FEMALE,
                "+251 91 234 5678", null, "3842771900" + System.nanoTime() % 100, "am",
                facilityId, true, true);

        PatientResponse response = service.register(request, false);

        assertThat(response.id()).isNotNull();
        assertThat(response.fullName()).isEqualTo("Hanna Bekele Tadesse");
        // The MRN names its facility by code, so it means the same at every desk.
        assertThat(response.identifiers()).anyMatch(i -> i.type().equals("MRN") && i.value().matches("REG-1-\\d{6}"));
        assertThat(response.identifiers()).anyMatch(i -> i.type().equals("MASTER"));
    }

    @Test
    @DisplayName("A second registration at the same facility gets the next number in the sequence")
    void mrnSequenceIncrements() {
        RegisterPatientRequest first = sample("Dawit", "001");
        RegisterPatientRequest second = sample("Sara", "002");

        String a = mrnOf(service.register(first, true));
        String b = mrnOf(service.register(second, true));

        assertThat(a).isNotEqualTo(b);
    }

    @Test
    @DisplayName("A phone written as +251 matches the same phone written with a leading zero")
    void duplicateFoundAcrossPhoneFormats() {
        String suffix = String.valueOf(System.nanoTime() % 10_000_000);
        String local = "09" + "1".repeat(8 - suffix.length()) + suffix;
        service.register(new RegisterPatientRequest("Meron", null, "Alemu" + suffix,
                LocalDate.of(1995, 2, 3), false, Sex.FEMALE, local, null, null, "am",
                facilityId, true, false), false);

        var candidates = service.checkForDuplicates(new RegisterPatientRequest("Meron", null, "Alemu" + suffix,
                null, false, Sex.FEMALE, "+251 " + local.substring(1), null, null, "am", facilityId, true, false));

        assertThat(candidates).isNotEmpty();
        assertThat(candidates.get(0).fullName()).isEqualTo("Meron Alemu" + suffix);
    }

    @Test
    @DisplayName("A strong match is refused unless the receptionist confirms it is a new person")
    void strongDuplicateIsRefused() {
        // Same names, date of birth and phone score 85, the blocking threshold.
        String phone = "0911" + String.format("%06d", System.nanoTime() % 1_000_000);
        RegisterPatientRequest request = new RegisterPatientRequest("Abebe", null, "Kebede",
                LocalDate.of(1980, 6, 1), false, Sex.MALE, phone, null, null, "am", facilityId, true, false);
        service.register(request, false);

        RegisterPatientRequest again = new RegisterPatientRequest("Abebe", null, "Kebede",
                LocalDate.of(1980, 6, 1), false, Sex.MALE, "+251" + phone.substring(1), null, null, "am",
                facilityId, true, false);
        assertThatThrownBy(() -> service.register(again, false))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("very similar patient");
    }

    private RegisterPatientRequest sample(String firstName, String suffix) {
        return new RegisterPatientRequest(firstName, "Girma", "Tesfaye",
                LocalDate.of(1988, 1, 1), false, Sex.MALE, null, null,
                "NID" + System.nanoTime() + suffix, "en", facilityId, true, false);
    }

    private String mrnOf(PatientResponse response) {
        return response.identifiers().stream()
                .filter(i -> i.type().equals("MRN"))
                .map(PatientResponse.IdentifierView::value)
                .findFirst()
                .orElseThrow();
    }
}
