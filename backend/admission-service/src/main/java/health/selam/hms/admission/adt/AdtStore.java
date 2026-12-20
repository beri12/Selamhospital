package health.selam.hms.admission.adt;

import health.selam.hms.admission.adt.AdtDtos.Occupant;
import health.selam.hms.admission.adt.AdtDtos.Stay;
import health.selam.hms.admission.adt.AdtDtos.TransferView;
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

/** Wards, beds, requests and admissions, always read within one organisation and facility. */
@Repository
public class AdtStore {

    public record Ward(UUID id, UUID organizationId, UUID facilityId, String name, String wardType, String floor,
                       boolean active) {}

    public record Bed(UUID id, UUID wardId, String wardName, String wardType, boolean wardActive, String label,
                      String bay, String status, String statusNote, Occupant occupant) {}

    public record Request(UUID id, UUID organizationId, UUID facilityId, UUID patientId, UUID encounterId,
                          String wardType, String urgency, String reason, String status, UUID requestedBy,
                          String requestedByName, Instant requestedAt, String cancelReason) {}

    public record Admission(UUID id, UUID organizationId, UUID facilityId, UUID patientId, UUID requestId,
                            UUID encounterId, String status, String admissionType, Instant admittedAt,
                            String admittedByName, UUID attendingDoctorId, String attendingDoctorName, String reason,
                            String dischargeSummary, String summarySignedByName, Instant summarySignedAt,
                            String clearanceBasis, String clearanceReference, String clearedByName, Instant clearedAt,
                            Instant dischargedAt, String dischargedByName, String destination) {
        public boolean live() {
            return "ADMITTED".equals(status) || "DISCHARGE_PLANNED".equals(status);
        }
    }

    private final NamedParameterJdbcTemplate jdbc;

    public AdtStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ----- wards and beds

    public void insertWard(Ward w, UUID by) {
        jdbc.update("""
                INSERT INTO wards (id, organization_id, facility_id, name, ward_type, floor, active, created_by)
                VALUES (:id, :org, :facility, :name, :type, :floor, TRUE, :by)""",
                new MapSqlParameterSource("id", w.id()).addValue("org", w.organizationId())
                        .addValue("facility", w.facilityId()).addValue("name", w.name()).addValue("type", w.wardType())
                        .addValue("floor", w.floor()).addValue("by", by));
    }

    public Optional<Ward> ward(UUID org, UUID facility, UUID id) {
        return jdbc.query("SELECT * FROM wards WHERE organization_id = :org AND facility_id = :facility AND id = :id",
                place(org, facility).addValue("id", id), AdtStore::ward).stream().findFirst();
    }

    public List<Ward> wards(UUID org, UUID facility) {
        return jdbc.query("SELECT * FROM wards WHERE organization_id = :org AND facility_id = :facility ORDER BY name",
                place(org, facility), AdtStore::ward);
    }

    public void insertBed(UUID id, Ward w, String label, String bay, UUID by, Instant at) {
        jdbc.update("""
                INSERT INTO beds (id, ward_id, facility_id, organization_id, label, bay, status, status_changed_at,
                    status_changed_by)
                VALUES (:id, :ward, :facility, :org, :label, :bay, 'FREE', :at, :by)""",
                new MapSqlParameterSource("id", id).addValue("ward", w.id()).addValue("facility", w.facilityId())
                        .addValue("org", w.organizationId()).addValue("label", label).addValue("bay", bay)
                        .addValue("at", Timestamp.from(at)).addValue("by", by));
    }

    private static final String BEDS = """
            SELECT b.*, w.name AS ward_name, w.ward_type, w.active AS ward_active,
                   a.id AS admission_id, a.patient_id, a.admission_date, a.attending_doctor_name,
                   a.status AS admission_status
              FROM beds b
              JOIN wards w ON w.id = b.ward_id
              LEFT JOIN bed_assignments ba ON ba.bed_id = b.id AND ba.released_at IS NULL
              LEFT JOIN admissions a ON a.id = ba.admission_id
             WHERE b.organization_id = :org AND b.facility_id = :facility""";

    public List<Bed> beds(UUID org, UUID facility) {
        return jdbc.query(BEDS + " ORDER BY w.name, b.label", place(org, facility), AdtStore::bed);
    }

    public Optional<Bed> bed(UUID org, UUID facility, UUID id) {
        return jdbc.query(BEDS + " AND b.id = :id", place(org, facility).addValue("id", id), AdtStore::bed)
                .stream().findFirst();
    }

    /** Locks the bed row for the rest of the transaction, so two nurses cannot fill it at once. */
    public Optional<Bed> lockBed(UUID org, UUID facility, UUID id) {
        jdbc.query("SELECT id FROM beds WHERE organization_id = :org AND facility_id = :facility AND id = :id FOR UPDATE",
                place(org, facility).addValue("id", id), (rs, i) -> rs.getObject(1));
        return bed(org, facility, id);
    }

    public void bedStatus(UUID bedId, String status, String note, UUID by, Instant at) {
        jdbc.update("""
                UPDATE beds SET status = :status, status_note = :note, status_changed_at = :at, status_changed_by = :by
                 WHERE id = :id""",
                new MapSqlParameterSource("id", bedId).addValue("status", status).addValue("note", note)
                        .addValue("at", Timestamp.from(at)).addValue("by", by));
    }

    // ----- requests

    public void insertRequest(Request r) {
        jdbc.update("""
                INSERT INTO admission_requests (id, organization_id, facility_id, patient_id, encounter_id,
                    requested_by, requested_by_name, ward_type, urgency, reason, status, requested_at)
                VALUES (:id, :org, :facility, :patient, :encounter, :by, :byName, :type, :urgency, :reason,
                    'WAITING', :at)""",
                new MapSqlParameterSource("id", r.id()).addValue("org", r.organizationId())
                        .addValue("facility", r.facilityId()).addValue("patient", r.patientId())
                        .addValue("encounter", r.encounterId()).addValue("by", r.requestedBy())
                        .addValue("byName", r.requestedByName()).addValue("type", r.wardType())
                        .addValue("urgency", r.urgency()).addValue("reason", r.reason())
                        .addValue("at", Timestamp.from(r.requestedAt())));
    }

    public List<Request> requests(UUID org, UUID facility, String status) {
        return jdbc.query("""
                SELECT * FROM admission_requests WHERE organization_id = :org AND facility_id = :facility
                   AND status = :status
                 ORDER BY CASE urgency WHEN 'EMERGENCY' THEN 0 WHEN 'URGENT' THEN 1 ELSE 2 END, requested_at""",
                place(org, facility).addValue("status", status), AdtStore::request);
    }

    public Optional<Request> lockRequest(UUID org, UUID facility, UUID id) {
        return jdbc.query("""
                SELECT * FROM admission_requests WHERE organization_id = :org AND facility_id = :facility
                   AND id = :id FOR UPDATE""", place(org, facility).addValue("id", id), AdtStore::request)
                .stream().findFirst();
    }

    public void closeRequest(UUID id, String status, UUID by, Instant at, String cancelReason) {
        jdbc.update("""
                UPDATE admission_requests SET status = :status, closed_by = :by, closed_at = :at,
                    cancel_reason = :reason WHERE id = :id AND status = 'WAITING'""",
                new MapSqlParameterSource("id", id).addValue("status", status).addValue("by", by)
                        .addValue("at", Timestamp.from(at)).addValue("reason", cancelReason));
    }

    // ----- admissions

    public void insertAdmission(Admission a, UUID admittedBy) {
        jdbc.update("""
                INSERT INTO admissions (id, organization_id, facility_id, patient_id, admission_request_id,
                    encounter_id, attending_doctor_id, attending_doctor_name, admission_type, admission_date, status,
                    admitted_by, admitted_by_name, reason)
                VALUES (:id, :org, :facility, :patient, :request, :encounter, :doctor, :doctorName, :type, :at,
                    'ADMITTED', :by, :byName, :reason)""",
                new MapSqlParameterSource("id", a.id()).addValue("org", a.organizationId())
                        .addValue("facility", a.facilityId()).addValue("patient", a.patientId())
                        .addValue("request", a.requestId()).addValue("encounter", a.encounterId())
                        .addValue("doctor", a.attendingDoctorId()).addValue("doctorName", a.attendingDoctorName())
                        .addValue("type", a.admissionType()).addValue("at", Timestamp.from(a.admittedAt()))
                        .addValue("by", admittedBy).addValue("byName", a.admittedByName())
                        .addValue("reason", a.reason()));
    }

    public Optional<Admission> admission(UUID org, UUID facility, UUID id) {
        return jdbc.query("SELECT * FROM admissions WHERE organization_id = :org AND facility_id = :facility AND id = :id",
                place(org, facility).addValue("id", id), AdtStore::admission).stream().findFirst();
    }

    public Optional<Admission> lockAdmission(UUID org, UUID facility, UUID id) {
        return jdbc.query("""
                SELECT * FROM admissions WHERE organization_id = :org AND facility_id = :facility AND id = :id
                   FOR UPDATE""", place(org, facility).addValue("id", id), AdtStore::admission).stream().findFirst();
    }

    public List<Admission> current(UUID org, UUID facility) {
        return jdbc.query("""
                SELECT * FROM admissions WHERE organization_id = :org AND facility_id = :facility
                   AND status IN ('ADMITTED', 'DISCHARGE_PLANNED') ORDER BY admission_date""",
                place(org, facility), AdtStore::admission);
    }

    public List<Admission> ofPatient(UUID org, UUID facility, UUID patient) {
        return jdbc.query("""
                SELECT * FROM admissions WHERE organization_id = :org AND facility_id = :facility
                   AND patient_id = :patient ORDER BY admission_date DESC LIMIT 20""",
                place(org, facility).addValue("patient", patient), AdtStore::admission);
    }

    public void signSummary(UUID id, String summary, UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE admissions SET discharge_summary = :summary, discharge_summary_signed = TRUE,
                    summary_signed_by = :by, summary_signed_by_name = :name, summary_signed_at = :at,
                    status = 'DISCHARGE_PLANNED', version = version + 1 WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("summary", summary).addValue("by", by)
                        .addValue("name", byName).addValue("at", Timestamp.from(at)));
    }

    public void clear(UUID id, String basis, String reference, UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE admissions SET final_invoice_settled = TRUE, clearance_basis = :basis,
                    clearance_reference = :reference, cleared_by = :by, cleared_by_name = :name, cleared_at = :at,
                    version = version + 1 WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("basis", basis).addValue("reference", reference)
                        .addValue("by", by).addValue("name", byName).addValue("at", Timestamp.from(at)));
    }

    public void discharge(UUID id, String destination, UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE admissions SET status = 'DISCHARGED', discharge_date = :at, discharged_by = :by,
                    discharged_by_name = :name, discharge_destination = :destination, version = version + 1
                 WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("destination", destination).addValue("by", by)
                        .addValue("name", byName).addValue("at", Timestamp.from(at)));
    }

    // ----- assignments and transfers

    public void assign(UUID admissionId, Bed bed, UUID by, String byName, Instant at) {
        jdbc.update("""
                INSERT INTO bed_assignments (id, admission_id, ward_id, bed_id, assigned_at, assigned_by,
                    assigned_by_name)
                VALUES (:id, :admission, :ward, :bed, :at, :by, :name)""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("admission", admissionId)
                        .addValue("ward", bed.wardId()).addValue("bed", bed.id()).addValue("at", Timestamp.from(at))
                        .addValue("by", by).addValue("name", byName));
    }

    /** Ends the admission's live assignment and returns the bed it held. */
    public Optional<UUID> release(UUID admissionId, UUID by, Instant at) {
        return jdbc.queryForList("""
                UPDATE bed_assignments SET released_at = :at, released_by = :by
                 WHERE admission_id = :admission AND released_at IS NULL RETURNING bed_id""",
                new MapSqlParameterSource("admission", admissionId).addValue("by", by)
                        .addValue("at", Timestamp.from(at)), UUID.class).stream().findFirst();
    }

    public List<Stay> stays(UUID admissionId) {
        return jdbc.query("""
                SELECT ba.*, w.name AS ward_name, b.label FROM bed_assignments ba
                  JOIN wards w ON w.id = ba.ward_id JOIN beds b ON b.id = ba.bed_id
                 WHERE ba.admission_id = :admission ORDER BY ba.assigned_at""",
                new MapSqlParameterSource("admission", admissionId),
                (rs, i) -> new Stay(rs.getObject("ward_id", UUID.class), rs.getString("ward_name"),
                        rs.getObject("bed_id", UUID.class), rs.getString("label"),
                        rs.getTimestamp("assigned_at").toInstant(), instant(rs.getTimestamp("released_at")),
                        rs.getString("assigned_by_name")));
    }

    public void transfer(UUID admissionId, UUID from, UUID to, String reason, UUID by, String byName, Instant at) {
        jdbc.update("""
                INSERT INTO bed_transfers (id, admission_id, from_bed_id, to_bed_id, reason, transferred_by,
                    transferred_by_name, transferred_at)
                VALUES (:id, :admission, :from, :to, :reason, :by, :name, :at)""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("admission", admissionId)
                        .addValue("from", from).addValue("to", to).addValue("reason", reason).addValue("by", by)
                        .addValue("name", byName).addValue("at", Timestamp.from(at)));
    }

    public List<TransferView> transfers(UUID admissionId) {
        return jdbc.query("""
                SELECT t.*, fw.name || ' ' || f.label AS from_bed, tw.name || ' ' || tb.label AS to_bed
                  FROM bed_transfers t
                  JOIN beds f ON f.id = t.from_bed_id JOIN wards fw ON fw.id = f.ward_id
                  JOIN beds tb ON tb.id = t.to_bed_id JOIN wards tw ON tw.id = tb.ward_id
                 WHERE t.admission_id = :admission ORDER BY t.transferred_at""",
                new MapSqlParameterSource("admission", admissionId),
                (rs, i) -> new TransferView(rs.getString("from_bed"), rs.getString("to_bed"), rs.getString("reason"),
                        rs.getString("transferred_by_name"), rs.getTimestamp("transferred_at").toInstant()));
    }

    // ----- mapping

    private static MapSqlParameterSource place(UUID org, UUID facility) {
        return new MapSqlParameterSource("org", org).addValue("facility", facility);
    }

    private static Ward ward(ResultSet rs, int i) throws SQLException {
        return new Ward(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                rs.getObject("facility_id", UUID.class), rs.getString("name"), rs.getString("ward_type"),
                rs.getString("floor"), rs.getBoolean("active"));
    }

    private static Bed bed(ResultSet rs, int i) throws SQLException {
        UUID admission = rs.getObject("admission_id", UUID.class);
        Occupant occupant = admission == null ? null : new Occupant(admission, rs.getObject("patient_id", UUID.class),
                rs.getTimestamp("admission_date").toInstant(), rs.getString("attending_doctor_name"),
                rs.getString("admission_status"));
        return new Bed(rs.getObject("id", UUID.class), rs.getObject("ward_id", UUID.class), rs.getString("ward_name"),
                rs.getString("ward_type"), rs.getBoolean("ward_active"), rs.getString("label"), rs.getString("bay"),
                rs.getString("status"), rs.getString("status_note"), occupant);
    }

    private static Request request(ResultSet rs, int i) throws SQLException {
        return new Request(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                rs.getObject("facility_id", UUID.class), rs.getObject("patient_id", UUID.class),
                rs.getObject("encounter_id", UUID.class), rs.getString("ward_type"), rs.getString("urgency"),
                rs.getString("reason"), rs.getString("status"), rs.getObject("requested_by", UUID.class),
                rs.getString("requested_by_name"), rs.getTimestamp("requested_at").toInstant(),
                rs.getString("cancel_reason"));
    }

    private static Admission admission(ResultSet rs, int i) throws SQLException {
        return new Admission(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                rs.getObject("facility_id", UUID.class), rs.getObject("patient_id", UUID.class),
                rs.getObject("admission_request_id", UUID.class), rs.getObject("encounter_id", UUID.class),
                rs.getString("status"), rs.getString("admission_type"), rs.getTimestamp("admission_date").toInstant(),
                rs.getString("admitted_by_name"), rs.getObject("attending_doctor_id", UUID.class),
                rs.getString("attending_doctor_name"), rs.getString("reason"), rs.getString("discharge_summary"),
                rs.getString("summary_signed_by_name"), instant(rs.getTimestamp("summary_signed_at")),
                rs.getString("clearance_basis"), rs.getString("clearance_reference"), rs.getString("cleared_by_name"),
                instant(rs.getTimestamp("cleared_at")), instant(rs.getTimestamp("discharge_date")),
                rs.getString("discharged_by_name"), rs.getString("discharge_destination"));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
