package health.selam.hms.clinical.consultation;

import health.selam.hms.clinical.consultation.ConsultationDtos.DiagnosisView;
import health.selam.hms.clinical.consultation.ConsultationDtos.EncounterSummary;
import health.selam.hms.clinical.consultation.ConsultationDtos.NoteView;
import health.selam.hms.clinical.consultation.ConsultationDtos.RecentEncounter;
import health.selam.hms.clinical.domain.EncounterStatus;
import health.selam.hms.clinical.domain.EncounterType;
import health.selam.hms.clinical.domain.NoteType;
import health.selam.hms.clinical.triage.TriageDtos.VitalView;
import health.selam.hms.clinical.triage.VitalKind;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Encounters, their note versions, diagnoses and vital signs. The database
 * refuses any change to a signed or cancelled encounter, so this class only
 * inserts, except to withdraw a diagnosis and to close an encounter.
 */
@Repository
public class EncounterStore {

    private final NamedParameterJdbcTemplate jdbc;

    public EncounterStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record EncounterRow(UUID id, UUID organizationId, UUID facilityId, UUID patientId, UUID ticketId,
                               UUID appointmentId, UUID triageId, EncounterType type, EncounterStatus status,
                               UUID clinicianId, String clinicianName, Instant startedAt, Instant signedAt,
                               String signedByName, Instant cancelledAt, String cancelReason) {

        public boolean open() {
            return status == EncounterStatus.IN_PROGRESS;
        }
    }

    /** False if the ticket or the patient already has an open encounter. */
    public boolean insert(EncounterRow e) {
        return jdbc.update("""
                INSERT INTO encounters (id, organization_id, facility_id, patient_id, appointment_id, queue_ticket_id,
                    triage_assessment_id, clinician_id, clinician_name, encounter_type, status, started_at)
                VALUES (:id, :org, :facility, :patient, :appointment, :ticket, :triage, :clinician, :clinicianName,
                    :type, 'IN_PROGRESS', :at)
                ON CONFLICT DO NOTHING""",
                new MapSqlParameterSource("id", e.id()).addValue("org", e.organizationId())
                        .addValue("facility", e.facilityId()).addValue("patient", e.patientId())
                        .addValue("appointment", e.appointmentId()).addValue("ticket", e.ticketId())
                        .addValue("triage", e.triageId()).addValue("clinician", e.clinicianId())
                        .addValue("clinicianName", e.clinicianName()).addValue("type", e.type().name())
                        .addValue("at", Timestamp.from(e.startedAt()))) == 1;
    }

    public Optional<EncounterRow> find(UUID organizationId, UUID facilityId, UUID id) {
        return one("organization_id = :org AND facility_id = :facility AND id = :id",
                scope(organizationId, facilityId).addValue("id", id), false);
    }

    /** The same, holding the row until the transaction ends, so writes to one encounter happen one at a time. */
    public Optional<EncounterRow> lock(UUID organizationId, UUID facilityId, UUID id) {
        return one("organization_id = :org AND facility_id = :facility AND id = :id",
                scope(organizationId, facilityId).addValue("id", id), true);
    }

    public Optional<EncounterRow> byTicket(UUID organizationId, UUID ticketId) {
        return one("organization_id = :org AND queue_ticket_id = :ticket AND status <> 'CANCELLED'",
                new MapSqlParameterSource("org", organizationId).addValue("ticket", ticketId), false);
    }

    public Optional<EncounterRow> openFor(UUID organizationId, UUID facilityId, UUID patientId) {
        return one("organization_id = :org AND facility_id = :facility AND patient_id = :patient "
                + "AND status = 'IN_PROGRESS'", scope(organizationId, facilityId).addValue("patient", patientId), false);
    }

    /** The newest triage of this patient for this ticket, at this facility. */
    public Optional<UUID> triageForTicket(UUID organizationId, UUID facilityId, UUID patientId, UUID ticketId) {
        return jdbc.query("""
                SELECT id FROM triage_assessments
                WHERE organization_id = :org AND facility_id = :facility AND patient_id = :patient
                  AND queue_ticket_id = :ticket
                ORDER BY assessed_at DESC LIMIT 1""",
                scope(organizationId, facilityId).addValue("patient", patientId).addValue("ticket", ticketId),
                (rs, i) -> rs.getObject("id", UUID.class)).stream().findFirst();
    }

    public boolean sign(UUID id, UUID by, String byName, Instant at) {
        return jdbc.update("""
                UPDATE encounters SET status = 'SIGNED', signed_by = :by, signed_by_name = :name, signed_at = :at,
                    ended_at = :at, version = version + 1
                WHERE id = :id AND status = 'IN_PROGRESS'""",
                new MapSqlParameterSource("id", id).addValue("by", by).addValue("name", byName)
                        .addValue("at", Timestamp.from(at))) == 1;
    }

    public boolean cancel(UUID id, UUID by, String reason, Instant at) {
        return jdbc.update("""
                UPDATE encounters SET status = 'CANCELLED', cancelled_by = :by, cancel_reason = :reason,
                    cancelled_at = :at, ended_at = :at, version = version + 1
                WHERE id = :id AND status = 'IN_PROGRESS'""",
                new MapSqlParameterSource("id", id).addValue("by", by).addValue("reason", reason)
                        .addValue("at", Timestamp.from(at))) == 1;
    }

    /** Newest first. */
    public List<EncounterSummary> ofPatient(UUID organizationId, UUID facilityId, UUID patientId, int limit) {
        return jdbc.query("""
                SELECT e.id, e.encounter_type, e.status, e.clinician_name, e.started_at, e.signed_at,
                       (SELECT d.diagnosis_code || ' ' || d.diagnosis_name FROM diagnoses d
                        WHERE d.encounter_id = e.id AND d.rank = 'PRIMARY' AND d.withdrawn_at IS NULL) AS primary_dx
                FROM encounters e
                WHERE e.organization_id = :org AND e.facility_id = :facility AND e.patient_id = :patient
                ORDER BY e.started_at DESC, e.id LIMIT :limit""",
                scope(organizationId, facilityId).addValue("patient", patientId).addValue("limit", limit),
                (rs, i) -> new EncounterSummary(rs.getObject("id", UUID.class),
                        EncounterType.valueOf(rs.getString("encounter_type")),
                        EncounterStatus.valueOf(rs.getString("status")), rs.getString("clinician_name"),
                        instant(rs, "started_at"), instant(rs, "signed_at"), rs.getString("primary_dx")));
    }

    /** A doctor's own consultations: those still to sign first, then the newest. */
    public List<RecentEncounter> ofClinician(UUID organizationId, UUID facilityId, UUID clinicianId, int limit) {
        return jdbc.query("""
                SELECT id, patient_id, encounter_type, status, started_at, signed_at FROM encounters
                WHERE organization_id = :org AND facility_id = :facility AND clinician_id = :clinician
                  AND status <> 'CANCELLED'
                ORDER BY (status = 'IN_PROGRESS') DESC, started_at DESC, id LIMIT :limit""",
                scope(organizationId, facilityId).addValue("clinician", clinicianId).addValue("limit", limit),
                (rs, i) -> new RecentEncounter(rs.getObject("id", UUID.class), rs.getObject("patient_id", UUID.class),
                        EncounterType.valueOf(rs.getString("encounter_type")),
                        EncounterStatus.valueOf(rs.getString("status")), instant(rs, "started_at"),
                        instant(rs, "signed_at")));
    }

    // Notes

    public record NewNote(UUID id, UUID encounterId, UUID organizationId, NoteType section, String content,
                          int version, UUID supersedesId, UUID authorId, String authorName, Instant at) {}

    /** False if another version of the section was saved first. */
    public boolean insertNote(NewNote n) {
        return jdbc.update("""
                INSERT INTO clinical_notes (id, encounter_id, organization_id, note_type, content, note_version,
                    supersedes_id, author_id, author_name, ai_assisted, created_at)
                VALUES (:id, :encounter, :org, :type, :content, :version, :supersedes, :author, :authorName,
                    FALSE, :at)
                ON CONFLICT DO NOTHING""",
                new MapSqlParameterSource("id", n.id()).addValue("encounter", n.encounterId())
                        .addValue("org", n.organizationId()).addValue("type", n.section().name())
                        .addValue("content", n.content()).addValue("version", n.version())
                        .addValue("supersedes", n.supersedesId()).addValue("author", n.authorId())
                        .addValue("authorName", n.authorName()).addValue("at", Timestamp.from(n.at()))) == 1;
    }

    /** The latest version of each section: the ones no later version replaces. Addenda are not included. */
    public List<NoteView> currentNotes(UUID encounterId) {
        return jdbc.query("""
                SELECT n.* FROM clinical_notes n
                WHERE n.encounter_id = :encounter AND n.note_type <> 'ADDENDUM'
                  AND NOT EXISTS (SELECT 1 FROM clinical_notes later WHERE later.supersedes_id = n.id)
                ORDER BY n.note_type""", new MapSqlParameterSource("encounter", encounterId), EncounterStore::note);
    }

    public Optional<NoteView> currentSection(UUID encounterId, NoteType section) {
        return currentNotes(encounterId).stream().filter(n -> n.section() == section).findFirst();
    }

    /** Every version of a section, newest first, so a reader can see what was known when. */
    public List<NoteView> sectionVersions(UUID encounterId, NoteType section) {
        return jdbc.query("""
                SELECT * FROM clinical_notes WHERE encounter_id = :encounter AND note_type = :type
                ORDER BY note_version DESC, created_at DESC""",
                new MapSqlParameterSource("encounter", encounterId).addValue("type", section.name()),
                EncounterStore::note);
    }

    public List<NoteView> addenda(UUID encounterId) {
        return jdbc.query("""
                SELECT * FROM clinical_notes WHERE encounter_id = :encounter AND note_type = 'ADDENDUM'
                ORDER BY created_at, id""", new MapSqlParameterSource("encounter", encounterId), EncounterStore::note);
    }

    // Diagnoses

    /** False if this would be a second active primary diagnosis. */
    public boolean insertDiagnosis(UUID id, UUID encounterId, UUID organizationId, String system, String code,
                                String name, String rank, UUID by, String byName, Instant at) {
        return jdbc.update("""
                INSERT INTO diagnoses (id, encounter_id, organization_id, coding_system, diagnosis_code,
                    diagnosis_name, rank, recorded_by, recorded_by_name, created_at)
                VALUES (:id, :encounter, :org, :system, :code, :name, :rank, :by, :byName, :at)
                ON CONFLICT DO NOTHING""",
                new MapSqlParameterSource("id", id).addValue("encounter", encounterId).addValue("org", organizationId)
                        .addValue("system", system).addValue("code", code).addValue("name", name)
                        .addValue("rank", rank).addValue("by", by).addValue("byName", byName)
                        .addValue("at", Timestamp.from(at))) == 1;
    }

    public boolean withdrawDiagnosis(UUID encounterId, UUID diagnosisId, UUID by, Instant at) {
        return jdbc.update("""
                UPDATE diagnoses SET withdrawn_at = :at, withdrawn_by = :by
                WHERE id = :id AND encounter_id = :encounter AND withdrawn_at IS NULL""",
                new MapSqlParameterSource("id", diagnosisId).addValue("encounter", encounterId)
                        .addValue("by", by).addValue("at", Timestamp.from(at))) == 1;
    }

    /** Active ones first: primary, then secondary in the order recorded; withdrawn ones after. */
    public List<DiagnosisView> diagnoses(UUID encounterId) {
        return jdbc.query("""
                SELECT * FROM diagnoses WHERE encounter_id = :encounter
                ORDER BY (withdrawn_at IS NOT NULL), (rank <> 'PRIMARY'), created_at, id""",
                new MapSqlParameterSource("encounter", encounterId),
                (rs, i) -> new DiagnosisView(rs.getObject("id", UUID.class), rs.getString("coding_system"),
                        rs.getString("diagnosis_code"), rs.getString("diagnosis_name"), rs.getString("rank"),
                        rs.getObject("recorded_by", UUID.class), rs.getString("recorded_by_name"),
                        instant(rs, "created_at"), instant(rs, "withdrawn_at")));
    }

    // Vital signs taken during the consultation

    public void insertVital(UUID encounterId, UUID patientId, UUID organizationId, VitalView v, UUID by, Instant at) {
        jdbc.update("""
                INSERT INTO vital_signs (id, encounter_id, patient_id, organization_id, measurement_type,
                    measurement_value, unit, abnormal_flag, measured_at, recorded_by)
                VALUES (:id, :encounter, :patient, :org, :type, :value, :unit, :flag, :at, :by)""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("encounter", encounterId)
                        .addValue("patient", patientId).addValue("org", organizationId)
                        .addValue("type", v.kind().name()).addValue("value", v.value()).addValue("unit", v.unit())
                        .addValue("flag", v.flag()).addValue("at", Timestamp.from(at)).addValue("by", by));
    }

    /** Newest first. */
    public List<VitalView> vitals(UUID encounterId) {
        return jdbc.query("""
                SELECT measurement_type, measurement_value, unit, abnormal_flag FROM vital_signs
                WHERE encounter_id = :encounter ORDER BY measured_at DESC, measurement_type""",
                new MapSqlParameterSource("encounter", encounterId), (rs, i) -> {
                    BigDecimal value = rs.getBigDecimal("measurement_value").stripTrailingZeros();
                    return new VitalView(VitalKind.valueOf(rs.getString("measurement_type")),
                            value.scale() < 0 ? value.setScale(0) : value, rs.getString("unit"),
                            rs.getString("abnormal_flag"));
                });
    }

    private Optional<EncounterRow> one(String where, MapSqlParameterSource params, boolean forUpdate) {
        return jdbc.query("SELECT * FROM encounters WHERE " + where + (forUpdate ? " FOR UPDATE" : ""), params,
                (rs, i) -> new EncounterRow(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                        rs.getObject("facility_id", UUID.class), rs.getObject("patient_id", UUID.class),
                        rs.getObject("queue_ticket_id", UUID.class), rs.getObject("appointment_id", UUID.class),
                        rs.getObject("triage_assessment_id", UUID.class),
                        EncounterType.valueOf(rs.getString("encounter_type")),
                        EncounterStatus.valueOf(rs.getString("status")), rs.getObject("clinician_id", UUID.class),
                        rs.getString("clinician_name"), instant(rs, "started_at"), instant(rs, "signed_at"),
                        rs.getString("signed_by_name"), instant(rs, "cancelled_at"), rs.getString("cancel_reason")))
                .stream().findFirst();
    }

    private static NoteView note(ResultSet rs, int i) throws SQLException {
        return new NoteView(rs.getObject("id", UUID.class), NoteType.valueOf(rs.getString("note_type")),
                rs.getString("content"), rs.getInt("note_version"), rs.getObject("supersedes_id", UUID.class),
                rs.getObject("author_id", UUID.class), rs.getString("author_name"), instant(rs, "created_at"));
    }

    private static MapSqlParameterSource scope(UUID organizationId, UUID facilityId) {
        return new MapSqlParameterSource("org", organizationId).addValue("facility", facilityId);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
