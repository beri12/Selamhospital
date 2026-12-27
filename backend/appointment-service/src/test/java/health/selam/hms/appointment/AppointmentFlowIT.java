package health.selam.hms.appointment;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import health.selam.hms.appointment.reference.DepartmentReference;
import health.selam.hms.appointment.reference.References;
import health.selam.hms.appointment.reference.StaffReference;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Sessions, booking, check-in and the queue over HTTP, with signed tokens
 * shaped as identity issues them, against a real PostgreSQL. References are
 * seeded as the consumers would store them (ReferenceEventsIT covers the
 * consumers); patients are answered by a stub of the patient service.
 *
 * The clock is pinned to Monday 4 January 2027, 08:00 in Addis Ababa.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppointmentFlowIT {

    static final String ISSUER = "http://identity.test";
    static final String ADDIS = "Africa/Addis_Ababa";
    static final Instant MONDAY_8AM = Instant.parse("2027-01-04T05:00:00Z");
    static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KeyPair KEYS;
    static final PatientServiceStub PATIENTS;
    static final TestClock CLOCK = new TestClock(MONDAY_8AM);

    static {
        postgres.start();
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KEYS = generator.generateKeyPair();
            PATIENTS = new PatientServiceStub();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.kafka.listener.auto-startup", () -> "false");
        registry.add("spring.kafka.producer.properties.max.block.ms", () -> "50");
        registry.add("selam.patients.service-url", PATIENTS::url);
    }

    @TestConfiguration
    static class TestBeans {
        @Bean
        @Primary
        JwtDecoder testDecoder() {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
            decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
            return decoder;
        }

        @Bean
        @Primary
        java.time.Clock testClock() {
            return CLOCK;
        }
    }

    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    @Autowired FacilityReferences facilities;
    @Autowired References references;
    @Autowired JdbcTemplate jdbc;
    @LocalServerPort int port;

    // One organisation per test, so tests do not see each other's queues and bookings.
    UUID org;
    UUID bole;
    UUID piassa;
    UUID opd;        // Bole outpatient clinic
    UUID lab;        // Bole laboratory: not a clinic
    UUID closedClinic;
    UUID drAbebe;    // doctor at Bole and Piassa
    UUID drHanna;    // doctor at Bole
    UUID nurseOnly;  // a nurse, not a doctor
    String admin;    // hospital administrator at Bole
    String desk;     // receptionist at Bole
    String doctor;   // Dr Abebe at Bole
    String doctorHanna;
    String nurse;
    String piassaAdmin;

    @BeforeEach
    void world() {
        CLOCK.set(MONDAY_8AM);
        PATIENTS.down = false;
        org = UUID.randomUUID();
        bole = UUID.randomUUID();
        piassa = UUID.randomUUID();
        opd = UUID.randomUUID();
        lab = UUID.randomUUID();
        closedClinic = UUID.randomUUID();
        drAbebe = UUID.randomUUID();
        drHanna = UUID.randomUUID();
        nurseOnly = UUID.randomUUID();
        Instant seen = Instant.parse("2026-12-01T00:00:00Z");
        facilities.apply(new FacilityReference(bole, org, null, "BOLE", "Selam Bole", "HOSPITAL", "ACTIVE", ADDIS), seen);
        facilities.apply(new FacilityReference(piassa, org, null, "PIASSA", "Selam Piassa", "HOSPITAL", "ACTIVE", ADDIS),
                seen);
        references.apply(new DepartmentReference(opd, org, bole, "OPD-GEN", "General outpatients", "CLINICAL",
                "ACTIVE"), seen);
        references.apply(new DepartmentReference(lab, org, bole, "LAB", "Laboratory", "DIAGNOSTIC", "ACTIVE"), seen);
        references.apply(new DepartmentReference(closedClinic, org, bole, "ENT", "Ear, nose and throat", "CLINICAL",
                "INACTIVE"), seen);
        references.apply(new StaffReference(drAbebe, org, "Abebe Kebede", List.of("DOCTOR"), List.of(bole, piassa),
                "ACTIVE"), seen);
        references.apply(new StaffReference(drHanna, org, "Hanna Girma", List.of("DOCTOR"), List.of(bole), "PENDING"),
                seen);
        references.apply(new StaffReference(nurseOnly, org, "Meron Tadesse", List.of("NURSE"), List.of(bole),
                "ACTIVE"), seen);
        admin = token(UUID.randomUUID(), bole, List.of(bole), "HOSPITAL_ADMIN", "schedule.manage");
        piassaAdmin = token(UUID.randomUUID(), piassa, List.of(bole, piassa), "HOSPITAL_ADMIN", "schedule.manage");
        desk = token(UUID.randomUUID(), bole, List.of(bole), "RECEPTIONIST", "appointment.manage", "queue.manage");
        doctor = token(drAbebe, bole, List.of(bole, piassa), "DOCTOR", "queue.call", "triage.record");
        doctorHanna = token(drHanna, bole, List.of(bole), "DOCTOR", "queue.call", "triage.record");
        nurse = token(nurseOnly, bole, List.of(bole), "NURSE", "queue.call", "triage.record");
    }

    @Test
    @DisplayName("A session is cut into slots; booking takes one, and only real, future, free slots can be booked")
    void sessionsAndBooking() {
        UUID schedule = session(admin, drAbebe, opd, "MONDAY", "09:00", "12:00", 20, "Room 4");

        JsonNode day = data(get("/api/v1/doctors/" + drAbebe + "/day?date=" + MONDAY, desk));
        assertThat(day.get("timeZone").asText()).isEqualTo(ADDIS);
        assertThat(day.get("slots")).hasSize(9);
        assertThat(day.get("slots").get(0).get("start").asText()).isEqualTo("2027-01-04T06:00:00Z"); // 09:00 local
        assertThat(day.get("slots").get(8).get("end").asText()).isEqualTo("2027-01-04T09:00:00Z");   // 12:00 local
        assertThat(day.get("slots").get(0).get("state").asText()).isEqualTo("FREE");

        UUID tsion = PATIENTS.patient("ACTIVE");
        ResponseEntity<String> booked = post("/api/v1/appointments", desk, book(tsion, drAbebe, "2027-01-04T06:20:00Z"));
        assertThat(booked.getStatusCode()).as(booked.getBody()).isEqualTo(HttpStatus.CREATED);
        JsonNode appointment = data(booked);
        assertThat(appointment.get("status").asText()).isEqualTo("BOOKED");
        assertThat(appointment.get("room").asText()).isEqualTo("Room 4");
        assertThat(appointment.get("doctorName").asText()).isEqualTo("Abebe Kebede");
        assertThat(appointment.get("departmentName").asText()).isEqualTo("General outpatients");
        assertThat(appointment.get("timeZone").asText()).isEqualTo("Africa/Addis_Ababa");
        assertThat(appointment.get("facilityId").asText()).isEqualTo(bole.toString());
        assertThat(PATIENTS.lastAuthorization).as("the patient was checked as the desk user").isEqualTo("Bearer " + desk);

        JsonNode after = data(get("/api/v1/doctors/" + drAbebe + "/day?date=" + MONDAY, desk)).get("slots").get(1);
        assertThat(after.get("state").asText()).isEqualTo("BOOKED");
        assertThat(after.get("appointmentId").asText()).isEqualTo(appointment.get("id").asText());

        // The doctor sees their own list and nobody else's; the whole facility's stays with the desk.
        assertThat(data(get("/api/v1/appointments/mine?date=" + MONDAY, doctor)))
                .extracting(a -> a.get("id").asText()).containsExactly(appointment.get("id").asText());
        assertThat(data(get("/api/v1/appointments/mine?date=" + MONDAY.plusDays(1), doctor))).isEmpty();
        assertThat(data(get("/api/v1/appointments/mine?date=" + MONDAY, doctorHanna))).isEmpty();
        assertThat(get("/api/v1/appointments?date=" + MONDAY, doctor).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Refusals, each with its own reason.
        assertThat(code(post("/api/v1/appointments", desk, book(PATIENTS.patient("ACTIVE"), drAbebe,
                "2027-01-04T06:20:00Z")))).isEqualTo("SLOT_TAKEN");
        assertThat(code(post("/api/v1/appointments", desk, book(PATIENTS.patient("ACTIVE"), drAbebe,
                "2027-01-04T06:25:00Z")))).as("off the slot grid").isEqualTo("SLOT_NOT_IN_SCHEDULE");
        assertThat(code(post("/api/v1/appointments", desk, book(PATIENTS.patient("ACTIVE"), drAbebe,
                "2027-01-05T06:00:00Z")))).as("Tuesday has no session").isEqualTo("SLOT_NOT_IN_SCHEDULE");
        assertThat(code(post("/api/v1/appointments", desk, book(UUID.randomUUID(), drAbebe,
                "2027-01-04T06:40:00Z")))).isEqualTo("PATIENT_NOT_FOUND");
        ResponseEntity<String> otherBranch = post("/api/v1/appointments", desk, book(PATIENTS.atAnotherBranch(),
                drAbebe, "2027-01-04T06:40:00Z"));
        assertThat(otherBranch.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(code(post("/api/v1/appointments", desk, book(PATIENTS.patient("MERGED"), drAbebe,
                "2027-01-04T06:40:00Z")))).isEqualTo("PATIENT_MERGED");
        PATIENTS.down = true;
        ResponseEntity<String> down = post("/api/v1/appointments", desk, book(PATIENTS.patient("ACTIVE"), drAbebe,
                "2027-01-04T06:40:00Z"));
        assertThat(down.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        PATIENTS.down = false;

        // The same patient cannot be with two doctors at once.
        session(admin, drHanna, opd, "MONDAY", "09:00", "10:00", 20, null);
        assertThat(code(post("/api/v1/appointments", desk, book(tsion, drHanna, "2027-01-04T06:20:00Z"))))
                .isEqualTo("PATIENT_ALREADY_BOOKED");

        // A slot that has started cannot be booked.
        CLOCK.set(Instant.parse("2027-01-04T06:30:00Z"));
        assertThat(code(post("/api/v1/appointments", desk, book(PATIENTS.patient("ACTIVE"), drAbebe,
                "2027-01-04T06:00:00Z")))).isEqualTo("SLOT_IN_PAST");
        assertThat(data(get("/api/v1/doctors/" + drAbebe + "/day?date=" + MONDAY, desk)).get("slots").get(0)
                .get("state").asText()).isEqualTo("PAST");

        // The events for other services carry identifiers, never names.
        Map<String, Object> event = jdbc.queryForMap("""
                SELECT aggregate_type, payload::text AS payload FROM outbox_event
                WHERE aggregate_id = ?::uuid AND event_type = 'AppointmentBooked'""", appointment.get("id").asText());
        assertThat(event.get("aggregate_type")).isEqualTo("appointment");
        assertThat(event.get("payload").toString()).contains(tsion.toString()).doesNotContain("Abebe");
        assertThat(schedule).isNotNull();
    }

    @Test
    @DisplayName("Sessions name a doctor who works here and an open clinic, and never clash for one doctor")
    void sessionRules() {
        session(admin, drAbebe, opd, "MONDAY", "09:00", "12:00", 20, null);

        assertThat(code(post("/api/v1/schedules", piassaAdmin, sessionBody(drAbebe, opd, "MONDAY", "11:00", "13:00",
                15, null)))).as("Piassa admin, Bole clinic").isEqualTo("DEPARTMENT_NOT_KNOWN");
        UUID piassaOpd = UUID.randomUUID();
        references.apply(new DepartmentReference(piassaOpd, org, piassa, "OPD", "Piassa outpatients", "CLINICAL",
                "ACTIVE"), Instant.parse("2026-12-01T00:00:00Z"));
        assertThat(code(post("/api/v1/schedules", piassaAdmin, sessionBody(drAbebe, piassaOpd, "MONDAY", "11:00",
                "13:00", 15, null)))).as("the same doctor at another facility, overlapping").isEqualTo("SCHEDULE_CLASH");
        assertThat(post("/api/v1/schedules", piassaAdmin, sessionBody(drAbebe, piassaOpd, "MONDAY", "13:00", "16:00",
                15, null)).getStatusCode()).as("back to back is fine").isEqualTo(HttpStatus.CREATED);

        assertThat(code(post("/api/v1/schedules", admin, sessionBody(nurseOnly, opd, "TUESDAY", "09:00", "12:00", 20,
                null)))).isEqualTo("DOCTOR_NOT_HERE");
        assertThat(code(post("/api/v1/schedules", admin, sessionBody(UUID.randomUUID(), opd, "TUESDAY", "09:00",
                "12:00", 20, null)))).isEqualTo("DOCTOR_NOT_KNOWN");
        assertThat(code(post("/api/v1/schedules", admin, sessionBody(drHanna, lab, "TUESDAY", "09:00", "12:00", 20,
                null)))).isEqualTo("DEPARTMENT_NOT_CLINIC");
        assertThat(code(post("/api/v1/schedules", admin, sessionBody(drHanna, closedClinic, "TUESDAY", "09:00",
                "12:00", 20, null)))).isEqualTo("DEPARTMENT_INACTIVE");
        assertThat(code(post("/api/v1/schedules", admin, sessionBody(drHanna, opd, "TUESDAY", "12:00", "09:00", 20,
                null)))).isEqualTo("SCHEDULE_TIMES");
        assertThat(post("/api/v1/schedules", desk, sessionBody(drHanna, opd, "TUESDAY", "09:00", "12:00", 20, null))
                .getStatusCode()).as("a receptionist books, but does not set up sessions").isEqualTo(HttpStatus.FORBIDDEN);

        // A suspended doctor keeps their sessions on record but cannot be booked.
        references.apply(new StaffReference(drAbebe, org, "Abebe Kebede", List.of("DOCTOR"), List.of(bole, piassa),
                "SUSPENDED"), Instant.parse("2026-12-02T00:00:00Z"));
        assertThat(code(post("/api/v1/appointments", desk, book(PATIENTS.patient("ACTIVE"), drAbebe,
                "2027-01-04T06:00:00Z")))).isEqualTo("DOCTOR_UNAVAILABLE");
        assertThat(data(get("/api/v1/doctors", desk)).toString()).doesNotContain("Abebe").contains("Hanna Girma");
    }

    @Test
    @DisplayName("Moving and cancelling free the slot; a session with patients booked cannot be ended under them")
    void moveCancelAndEnd() {
        UUID schedule = session(admin, drAbebe, opd, "MONDAY", "09:00", "12:00", 20, null);
        UUID patient = PATIENTS.patient("ACTIVE");
        String id = data(post("/api/v1/appointments", desk, book(patient, drAbebe, "2027-01-11T06:00:00Z")))
                .get("id").asText();

        JsonNode moved = data(post("/api/v1/appointments/" + id + "/reschedule", desk,
                Map.of("start", "2027-01-11T07:00:00Z")));
        assertThat(moved.get("start").asText()).isEqualTo("2027-01-11T07:00:00Z");
        assertThat(post("/api/v1/appointments", desk, book(PATIENTS.patient("ACTIVE"), drAbebe,
                "2027-01-11T06:00:00Z")).getStatusCode()).as("the old slot is free again").isEqualTo(HttpStatus.CREATED);

        assertThat(code(post("/api/v1/schedules/" + schedule + "/end", admin, Map.of("lastDay", "2027-01-08"))))
                .isEqualTo("SCHEDULE_HAS_BOOKINGS");
        assertThat(code(post("/api/v1/appointments/" + id + "/cancel", desk, Map.of("reason", " "))))
                .as("a reason is required").isEqualTo("VALIDATION_FAILED");
        JsonNode cancelled = data(post("/api/v1/appointments/" + id + "/cancel", desk,
                Map.of("reason", "Patient travelling")));
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("cancelReason").asText()).isEqualTo("Patient travelling");
        assertThat(code(post("/api/v1/appointments/" + id + "/cancel", desk, Map.of("reason", "again"))))
                .isEqualTo("APPOINTMENT_STATE");
        assertThat(post("/api/v1/appointments", desk, book(PATIENTS.patient("ACTIVE"), drAbebe,
                "2027-01-11T07:00:00Z")).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(code(post("/api/v1/appointments/" + id + "/no-show", desk, null))).isEqualTo("APPOINTMENT_STATE");
        JsonNode history = data(get("/api/v1/appointments?patientId=" + patient, desk));
        assertThat(history).hasSize(1);
        assertThat(history.get(0).get("status").asText()).isEqualTo("CANCELLED");
        assertThat(code(get("/api/v1/appointments", desk))).isEqualTo("DATE_REQUIRED");

        // The other two bookings on the 11th still hold the session open.
        assertThat(code(post("/api/v1/schedules/" + schedule + "/end", admin, Map.of("lastDay", "2027-01-08"))))
                .isEqualTo("SCHEDULE_HAS_BOOKINGS");
        JsonNode ended = data(post("/api/v1/schedules/" + schedule + "/end", admin, Map.of("lastDay", "2027-01-11")));
        assertThat(ended.get("validTo").asText()).isEqualTo("2027-01-11");
        assertThat(data(get("/api/v1/doctors/" + drAbebe + "/day?date=2027-01-18", desk)).get("slots")).isEmpty();
    }

    @Test
    @DisplayName("Check-in issues a ticket; the queue runs by triage then arrival, and the appointment follows it")
    void checkInAndQueue() {
        session(admin, drAbebe, opd, "MONDAY", "09:00", "12:00", 20, "Room 4");
        UUID tsion = PATIENTS.patient("ACTIVE");
        UUID dawit = PATIENTS.patient("ACTIVE");
        String today = data(post("/api/v1/appointments", desk, book(tsion, drAbebe, "2027-01-04T06:00:00Z")))
                .get("id").asText();
        String nextWeek = data(post("/api/v1/appointments", desk, book(dawit, drAbebe, "2027-01-11T06:00:00Z")))
                .get("id").asText();

        assertThat(code(post("/api/v1/appointments/" + nextWeek + "/check-in", desk, null))).isEqualTo("NOT_TODAY");
        JsonNode checkedIn = data(post("/api/v1/appointments/" + today + "/check-in", desk, null));
        assertThat(checkedIn.get("status").asText()).isEqualTo("CHECKED_IN");
        assertThat(checkedIn.get("ticketNumber").asText()).isEqualTo("OPDGEN-001");

        UUID walkIn = PATIENTS.patient("ACTIVE");
        JsonNode ticket = data(post("/api/v1/clinics/" + opd + "/queue", desk, Map.of("patientId", walkIn)));
        assertThat(ticket.get("number").asText()).isEqualTo("OPDGEN-002");
        assertThat(ticket.get("triageLevel").isNull()).as("not triaged until someone records it").isTrue();
        assertThat(code(post("/api/v1/clinics/" + opd + "/queue", desk, Map.of("patientId", walkIn))))
                .isEqualTo("PATIENT_ALREADY_QUEUED");
        assertThat(code(post("/api/v1/clinics/" + lab + "/queue", desk, Map.of("patientId", walkIn))))
                .isEqualTo("DEPARTMENT_NOT_CLINIC");

        // Triage arrives from the clinical service. Blue goes behind a later
        // arrival who has not been triaged yet.
        UUID bookedTicket = UUID.fromString(checkedIn.get("ticketId").asText());
        assertThat(triaged(bookedTicket, tsion, "BLUE", MONDAY_8AM.plusSeconds(60))).isTrue();
        assertThat(data(get("/api/v1/clinics/" + opd + "/queue", nurse)).get("tickets"))
                .extracting(t -> t.get("number").asText()).containsExactly("OPDGEN-002", "OPDGEN-001");

        // The nurse triages the walk-in as urgent: they go to the top.
        String walkInTicket = ticket.get("id").asText();
        UUID walkInId = UUID.fromString(walkInTicket);
        assertThat(triaged(walkInId, tsion, "RED", MONDAY_8AM.plusSeconds(90)))
                .as("an assessment of another patient does not move this ticket").isFalse();
        assertThat(triaged(walkInId, walkIn, "ORANGE", MONDAY_8AM.plusSeconds(120))).isTrue();
        assertThat(triaged(walkInId, walkIn, "BLUE", MONDAY_8AM.plusSeconds(100)))
                .as("an older assessment arriving late changes nothing").isFalse();
        assertThat(triaged(walkInId, walkIn, "ORANGE", MONDAY_8AM.minusSeconds(86_400)))
                .as("an assessment from another day changes nothing").isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'QueueTicketTriaged' "
                + "AND organization_id = ?", Integer.class, org)).isEqualTo(2);
        JsonNode board = data(get("/api/v1/clinics/" + opd + "/queue", nurse));
        assertThat(board.get("tickets")).extracting(t -> t.get("number").asText())
                .containsExactly("OPDGEN-002", "OPDGEN-001");
        assertThat(board.get("tickets").get(1).get("doctorName").asText()).isEqualTo("Abebe Kebede");

        assertThat(post("/api/v1/clinics/" + opd + "/queue/call-next", desk, null).getStatusCode())
                .as("a receptionist does not call patients in").isEqualTo(HttpStatus.FORBIDDEN);
        JsonNode called = data(post("/api/v1/clinics/" + opd + "/queue/call-next", doctor, Map.of("room", "Room 4")));
        assertThat(called.get("number").asText()).isEqualTo("OPDGEN-002");
        assertThat(called.get("status").asText()).isEqualTo("CALLED");
        assertThat(code(post("/api/v1/tickets/" + walkInTicket + "/complete", doctor, null))).isEqualTo("TICKET_STATE");
        post("/api/v1/tickets/" + walkInTicket + "/start", doctor, null);
        assertThat(triaged(walkInId, walkIn, "RED", MONDAY_8AM.plusSeconds(600)))
                .as("once in the room, the queue order no longer matters").isFalse();
        post("/api/v1/tickets/" + walkInTicket + "/complete", doctor, null);

        // Then the booked patient: the room comes from the session when none is given.
        JsonNode second = data(post("/api/v1/clinics/" + opd + "/queue/call-next", doctor, null));
        assertThat(second.get("number").asText()).isEqualTo("OPDGEN-001");
        assertThat(second.get("room").asText()).isEqualTo("Room 4");
        post("/api/v1/tickets/" + second.get("id").asText() + "/start", doctor, null);
        assertThat(data(get("/api/v1/appointments/" + today, desk)).get("status").asText()).isEqualTo("IN_CONSULTATION");
        post("/api/v1/tickets/" + second.get("id").asText() + "/complete", doctor, null);
        assertThat(data(get("/api/v1/appointments/" + today, desk)).get("status").asText()).isEqualTo("COMPLETED");

        JsonNode end = data(get("/api/v1/clinics/" + opd + "/queue", desk));
        assertThat(end.get("tickets")).isEmpty();
        assertThat(end.get("servedToday").asInt()).isEqualTo(2);
        assertThat(end.get("timeZone").asText()).isEqualTo("Africa/Addis_Ababa");
        assertThat(code(post("/api/v1/clinics/" + opd + "/queue/call-next", doctor, null))).isEqualTo("QUEUE_EMPTY");

        // A patient who leaves before being seen is recorded as not attending.
        UUID leaver = PATIENTS.patient("ACTIVE");
        String leaverAppointment = data(post("/api/v1/appointments", desk, book(leaver, drAbebe,
                "2027-01-04T07:00:00Z"))).get("id").asText();
        String leaverTicket = data(post("/api/v1/appointments/" + leaverAppointment + "/check-in", desk, null))
                .get("ticketId").asText();
        post("/api/v1/tickets/" + leaverTicket + "/abandon", desk, null);
        assertThat(data(get("/api/v1/appointments/" + leaverAppointment, desk)).get("status").asText())
                .isEqualTo("DID_NOT_ATTEND");

        // Tomorrow the queue starts again from 001, and yesterday's tickets cannot be called.
        CLOCK.set(Instant.parse("2027-01-05T05:00:00Z"));
        assertThat(data(get("/api/v1/clinics/" + opd + "/queue", desk)).get("tickets")).isEmpty();
        assertThat(code(post("/api/v1/tickets/" + leaverTicket + "/call", doctor, null))).isEqualTo("TICKET_EXPIRED");
        assertThat(data(post("/api/v1/clinics/" + opd + "/queue", desk, Map.of("patientId", tsion))).get("number")
                .asText()).isEqualTo("OPDGEN-001");
    }

    @Test
    @DisplayName("Desks booking one slot at once: one wins. Rooms calling at once: each gets a different patient")
    void concurrency() throws Exception {
        session(admin, drAbebe, opd, "MONDAY", "09:00", "12:00", 20, null);
        List<Callable<Integer>> bookings = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            UUID patient = PATIENTS.patient("ACTIVE");
            bookings.add(() -> post("/api/v1/appointments", desk, book(patient, drAbebe, "2027-01-04T08:00:00Z"))
                    .getStatusCode().value());
        }
        assertThat(all(bookings)).containsOnly(201, 409).filteredOn(c -> c == 201).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM appointments WHERE doctor_id = ? AND status = 'BOOKED'",
                Integer.class, drAbebe)).isEqualTo(1);

        for (int i = 0; i < 6; i++) {
            post("/api/v1/clinics/" + opd + "/queue", desk, Map.of("patientId", PATIENTS.patient("ACTIVE")));
        }
        List<Callable<String>> calls = new ArrayList<>();
        for (String clinician : List.of(doctor, doctorHanna, nurse)) {
            calls.add(() -> data(post("/api/v1/clinics/" + opd + "/queue/call-next", clinician, null)).get("id").asText());
        }
        assertThat(all(calls)).doesNotHaveDuplicates().hasSize(3);
    }

    @Test
    @DisplayName("An open queue screen hears that its queue changed, with no patient detail in the message")
    void liveUpdates() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/clinics/" + opd
                + "/queue/stream")).header("Authorization", "Bearer " + nurse).GET().build();
        HttpResponse<java.io.InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");

        List<String> lines = new CopyOnWriteArrayList<>();
        CountDownLatch heard = new CountDownLatch(1);
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    lines.add(line);
                    if (line.equals("event:queue")) {
                        heard.countDown();
                    }
                }
            } catch (Exception ignored) {
                // closed at the end of the test
            }
        });
        reader.setDaemon(true);
        reader.start();

        UUID patient = PATIENTS.patient("ACTIVE");
        post("/api/v1/clinics/" + opd + "/queue", desk, Map.of("patientId", patient));
        assertThat(heard.await(10, TimeUnit.SECONDS)).as("the screen heard the change: " + lines).isTrue();
        assertThat(String.join("\n", lines)).contains("event:ready").contains(opd.toString())
                .doesNotContain(patient.toString());
        response.body().close();

        HttpResponse<String> refused = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/clinics/" + opd + "/queue/stream")).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(refused.statusCode()).as("no token, no stream").isEqualTo(401);
    }

    @Test
    @DisplayName("Another facility or organisation sees none of it")
    void isolation() {
        session(admin, drAbebe, opd, "MONDAY", "09:00", "12:00", 20, null);
        String id = data(post("/api/v1/appointments", desk, book(PATIENTS.patient("ACTIVE"), drAbebe,
                "2027-01-04T06:00:00Z"))).get("id").asText();

        String piassaDesk = token(UUID.randomUUID(), piassa, List.of(piassa), "RECEPTIONIST", "appointment.manage",
                "queue.manage");
        assertThat(get("/api/v1/appointments/" + id, piassaDesk).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(data(get("/api/v1/appointments?date=" + MONDAY, piassaDesk))).isEmpty();
        assertThat(get("/api/v1/clinics/" + opd + "/queue", piassaDesk).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        String outsider = tokenIn(UUID.randomUUID(), UUID.randomUUID(), bole, List.of(bole), "RECEPTIONIST",
                "appointment.manage", "queue.manage");
        assertThat(code(get("/api/v1/appointments/" + id, outsider))).as("facility of another organisation")
                .isEqualTo("FACILITY_NOT_KNOWN");

        String unassigned = token(UUID.randomUUID(), piassa, List.of(bole), "RECEPTIONIST", "appointment.manage");
        assertThat(get("/api/v1/appointments?date=" + MONDAY, unassigned).getStatusCode())
                .as("a token naming a facility the user is not assigned to").isEqualTo(HttpStatus.FORBIDDEN);

        facilities.apply(new FacilityReference(bole, org, null, "BOLE", "Selam Bole", "HOSPITAL", "INACTIVE", ADDIS),
                Instant.parse("2026-12-05T00:00:00Z"));
        assertThat(code(post("/api/v1/appointments", desk, book(PATIENTS.patient("ACTIVE"), drAbebe,
                "2027-01-04T06:20:00Z")))).as("a closed facility books no one").isEqualTo("FACILITY_INACTIVE");
        assertThat(data(get("/api/v1/appointments?date=" + MONDAY, desk))).as("but its day stays readable").hasSize(1);
    }

    // ---------------------------------------------------------------------------------------------

    UUID session(String token, UUID doctorId, UUID department, String day, String from, String to, int minutes,
                 String room) {
        ResponseEntity<String> created = post("/api/v1/schedules", token,
                sessionBody(doctorId, department, day, from, to, minutes, room));
        assertThat(created.getStatusCode()).as(created.getBody()).isEqualTo(HttpStatus.CREATED);
        return UUID.fromString(data(created).get("id").asText());
    }

    static Map<String, Object> sessionBody(UUID doctorId, UUID department, String day, String from, String to,
                                           int minutes, String room) {
        Map<String, Object> body = new HashMap<>();
        body.put("doctorId", doctorId);
        body.put("departmentId", department);
        body.put("day", day);
        body.put("startTime", from);
        body.put("endTime", to);
        body.put("slotMinutes", minutes);
        body.put("room", room);
        body.put("validFrom", MONDAY.toString());
        return body;
    }

    static Map<String, Object> book(UUID patient, UUID doctorId, String start) {
        return Map.of("patientId", patient, "doctorId", doctorId, "start", start, "type", "CONSULTATION");
    }

    @Autowired health.selam.hms.appointment.queue.QueueService queueService;

    /** As the consumer does when TriageRecorded arrives from the clinical service. */
    boolean triaged(UUID ticket, UUID patient, String level, Instant at) {
        return queueService.applyTriage(new health.selam.hms.appointment.queue.QueueService.TriageRecorded(
                UUID.randomUUID(), org, bole, patient, ticket, level, at));
    }

    String token(UUID user, UUID facility, List<UUID> allowed, String role, String... permissions) {
        return tokenIn(org, user, facility, allowed, role, permissions);
    }

    static String tokenIn(UUID organization, UUID user, UUID facility, List<UUID> allowed, String role,
                          String... permissions) {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) KEYS.getPublic()).privateKey(KEYS.getPrivate()).keyID("test")
                .build();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER).subject(user.toString()).issuedAt(now).expiresAt(now.plusSeconds(900))
                .claim("sid", UUID.randomUUID().toString())
                .claim("organization_id", organization.toString())
                .claim("facility_id", facility.toString())
                .claim("allowed_facilities", allowed.stream().map(UUID::toString).toList())
                .claim("roles", List.of(role))
                .claim("permissions", List.of(permissions))
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).keyId("test").build(),
                claims)).getTokenValue();
    }

    static <T> List<T> all(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> t : tasks) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return t.call();
                }));
            }
            go.countDown();
            List<T> out = new ArrayList<>();
            for (Future<T> f : futures) {
                out.add(f.get(30, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    ResponseEntity<String> get(String path, String token) {
        return exchange(HttpMethod.GET, path, token, null);
    }

    ResponseEntity<String> post(String path, String token, Object body) {
        return exchange(HttpMethod.POST, path, token, body);
    }

    ResponseEntity<String> exchange(HttpMethod method, String path, String token, Object body) {
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    JsonNode read(ResponseEntity<String> response) {
        try {
            return json.readTree(response.getBody());
        } catch (Exception e) {
            throw new AssertionError("Not JSON (" + response.getStatusCode() + "): " + response.getBody(), e);
        }
    }

    JsonNode data(ResponseEntity<String> response) {
        assertThat(response.getStatusCode().is2xxSuccessful()).as(response.getBody()).isTrue();
        return read(response).get("data");
    }

    String code(ResponseEntity<String> response) {
        return read(response).path("error").path("code").asText(null);
    }

    static Duration seconds(int s) {
        return Duration.ofSeconds(s);
    }
}
