package health.selam.hms.clinical.access;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CareAccessStore {

    public record Grant(UUID id, UUID organizationId, UUID facilityId, UUID patientId, UUID userId, String userName,
                        String reason, Instant openedAt, Instant expiresAt, UUID reviewedBy, String reviewedByName,
                        Instant reviewedAt, String reviewOutcome, String reviewNote) {}

    private final NamedParameterJdbcTemplate jdbc;

    public CareAccessStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Keeps the latest status of a ticket, by when it happened; a late, older event changes nothing. */
    public void attendance(UUID ticketId, UUID org, UUID facility, UUID patient, String status, Instant at) {
        jdbc.update("""
                INSERT INTO patient_attendance (ticket_id, organization_id, facility_id, patient_id, status, updated_at)
                VALUES (:ticket, :org, :facility, :patient, :status, :at)
                ON CONFLICT (ticket_id) DO UPDATE SET status = EXCLUDED.status, updated_at = EXCLUDED.updated_at
                WHERE patient_attendance.updated_at <= EXCLUDED.updated_at""",
                new MapSqlParameterSource("ticket", ticketId).addValue("org", org).addValue("facility", facility)
                        .addValue("patient", patient).addValue("status", status).addValue("at", Timestamp.from(at)));
    }

    /** Keeps the latest state of an inpatient stay, by when it happened. */
    public void stay(UUID admissionId, UUID org, UUID facility, UUID patient, String status, Instant at,
                     Instant startedAt) {
        jdbc.update("""
                INSERT INTO patient_stays (admission_id, organization_id, facility_id, patient_id, status, updated_at,
                                           started_at)
                VALUES (:admission, :org, :facility, :patient, :status, :at, :started)
                ON CONFLICT (admission_id) DO UPDATE SET status = EXCLUDED.status, updated_at = EXCLUDED.updated_at,
                    started_at = LEAST(patient_stays.started_at, EXCLUDED.started_at)
                WHERE patient_stays.updated_at <= EXCLUDED.updated_at AND patient_stays.status <> 'DISCHARGED'""",
                new MapSqlParameterSource("admission", admissionId).addValue("org", org).addValue("facility", facility)
                        .addValue("patient", patient).addValue("status", status).addValue("at", Timestamp.from(at))
                        .addValue("started", Timestamp.from(startedAt)));
    }

    /**
     * Why the user is in the patient's care team at this facility, or empty.
     * The first basis found is returned; see CareAccess for the rules.
     */
    public Optional<String> relationship(UUID org, UUID facility, UUID patient, UUID user,
                                         Instant attendingSince, Instant recentSince) {
        MapSqlParameterSource p = new MapSqlParameterSource("org", org).addValue("facility", facility)
                .addValue("patient", patient).addValue("user", user)
                .addValue("attending", Timestamp.from(attendingSince)).addValue("recent", Timestamp.from(recentSince));
        return jdbc.queryForList("""
                SELECT 'ATTENDING' AS basis FROM patient_attendance
                 WHERE organization_id = :org AND facility_id = :facility AND patient_id = :patient
                   AND (status IN ('WAITING', 'CALLED', 'IN_ROOM') OR updated_at >= :attending)
                UNION ALL
                SELECT 'ADMITTED' FROM patient_stays
                 WHERE organization_id = :org AND facility_id = :facility AND patient_id = :patient
                   AND (status = 'ADMITTED' OR updated_at >= :attending)
                UNION ALL
                SELECT 'CLINICIAN' FROM encounters
                 WHERE organization_id = :org AND facility_id = :facility AND patient_id = :patient
                   AND clinician_id = :user AND (status = 'IN_PROGRESS' OR started_at >= :recent)
                UNION ALL
                SELECT 'TRIAGE' FROM triage_assessments
                 WHERE organization_id = :org AND facility_id = :facility AND patient_id = :patient
                   AND assessed_by = :user AND assessed_at >= :recent
                UNION ALL
                SELECT 'NOTE' FROM clinical_notes n JOIN encounters e ON e.id = n.encounter_id
                 WHERE e.organization_id = :org AND e.facility_id = :facility AND e.patient_id = :patient
                   AND n.author_id = :user AND n.created_at >= :recent
                LIMIT 1""", p, String.class).stream().findFirst();
    }

    public Optional<Grant> activeGrant(UUID org, UUID facility, UUID patient, UUID user, Instant now) {
        return jdbc.query("""
                SELECT * FROM break_glass_grants
                 WHERE organization_id = :org AND facility_id = :facility AND patient_id = :patient
                   AND user_id = :user AND opened_at <= :now AND expires_at > :now
                 ORDER BY expires_at DESC LIMIT 1""",
                new MapSqlParameterSource("org", org).addValue("facility", facility).addValue("patient", patient)
                        .addValue("user", user).addValue("now", Timestamp.from(now)), CareAccessStore::grant)
                .stream().findFirst();
    }

    public void insert(Grant g) {
        jdbc.update("""
                INSERT INTO break_glass_grants (id, organization_id, facility_id, patient_id, user_id, user_name,
                    reason, opened_at, expires_at)
                VALUES (:id, :org, :facility, :patient, :user, :name, :reason, :opened, :expires)""",
                new MapSqlParameterSource("id", g.id()).addValue("org", g.organizationId())
                        .addValue("facility", g.facilityId()).addValue("patient", g.patientId())
                        .addValue("user", g.userId()).addValue("name", g.userName()).addValue("reason", g.reason())
                        .addValue("opened", Timestamp.from(g.openedAt()))
                        .addValue("expires", Timestamp.from(g.expiresAt())));
    }

    public Optional<Grant> lock(UUID org, UUID id) {
        return jdbc.query("SELECT * FROM break_glass_grants WHERE organization_id = :org AND id = :id FOR UPDATE",
                new MapSqlParameterSource("org", org).addValue("id", id), CareAccessStore::grant).stream().findFirst();
    }

    public void review(UUID id, UUID by, String byName, Instant at, String outcome, String note) {
        jdbc.update("""
                UPDATE break_glass_grants SET reviewed_by = :by, reviewed_by_name = :name, reviewed_at = :at,
                    review_outcome = :outcome, review_note = :note
                 WHERE id = :id AND reviewed_at IS NULL""",
                new MapSqlParameterSource("id", id).addValue("by", by).addValue("name", byName)
                        .addValue("at", Timestamp.from(at)).addValue("outcome", outcome).addValue("note", note));
    }

    /** The organisation's grants, oldest unreviewed first, then the latest reviewed. */
    public List<Grant> list(UUID org, boolean unreviewedOnly, int limit) {
        return jdbc.query("""
                SELECT * FROM break_glass_grants WHERE organization_id = :org
                   AND (:unreviewed = FALSE OR reviewed_at IS NULL)
                 ORDER BY (reviewed_at IS NULL) DESC,
                          CASE WHEN reviewed_at IS NULL THEN opened_at END ASC,
                          opened_at DESC
                 LIMIT :limit""",
                new MapSqlParameterSource("org", org).addValue("unreviewed", unreviewedOnly).addValue("limit", limit),
                CareAccessStore::grant);
    }

    private static Grant grant(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Grant(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                rs.getObject("facility_id", UUID.class), rs.getObject("patient_id", UUID.class),
                rs.getObject("user_id", UUID.class), rs.getString("user_name"), rs.getString("reason"),
                rs.getTimestamp("opened_at").toInstant(), rs.getTimestamp("expires_at").toInstant(),
                rs.getObject("reviewed_by", UUID.class), rs.getString("reviewed_by_name"),
                instant(rs.getTimestamp("reviewed_at")), rs.getString("review_outcome"), rs.getString("review_note"));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
