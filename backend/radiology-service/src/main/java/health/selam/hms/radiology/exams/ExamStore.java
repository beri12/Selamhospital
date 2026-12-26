package health.selam.hms.radiology.exams;

import health.selam.hms.radiology.exams.ExamDtos.ContrastRequest;
import health.selam.hms.radiology.exams.ExamDtos.ContrastView;
import health.selam.hms.radiology.exams.ExamDtos.IncomingOrder;
import health.selam.hms.radiology.exams.ExamDtos.ReportView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Exams, contrast and reports, in SQL. Every read of an exam is scoped to an organisation and a facility. */
@Repository
public class ExamStore {

    public record ExamRow(UUID id, UUID clinicalOrderId, UUID organizationId, UUID facilityId, UUID patientId,
                          UUID encounterId, UUID procedureId, String procedureCode, String procedureName,
                          String modality, String contrast, String priority, String status, String refusedReason,
                          Instant orderedAt, UUID orderedBy, String orderedByName, String accessionNumber,
                          Instant scheduledAt, String room, String scheduledByName, Instant arrivedAt,
                          String arrivedByName, Instant startedAt, String startedByName, Instant completedAt,
                          String completedByName, String studyInstanceUid, Integer seriesCount, Integer imageCount,
                          Instant cancelledAt, String cancelledReason, Instant reviewedAt, String reviewedByName,
                          String pacsPatientId, String stationAet, String worklistId, String worklistStatus,
                          String worklistError, String imageIssue, Instant imagesCheckedAt,
                          String clinicalQuestion) {}

    public record ReportRow(UUID id, String kind, String status, long version, UUID authorId) {}

    private static final String PRIORITY_ORDER =
            "CASE e.priority WHEN 'STAT' THEN 0 WHEN 'URGENT' THEN 1 ELSE 2 END, e.ordered_at";

    private final NamedParameterJdbcTemplate jdbc;

    public ExamStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** False when the clinical order has already arrived: events can be delivered twice. */
    public boolean insert(UUID id, IncomingOrder in, UUID procedureId, String name, String modality, String contrast,
                          String status, String refusedReason) {
        return jdbc.update("""
                INSERT INTO imaging_exams (id, organization_id, facility_id, patient_id, encounter_id,
                    clinical_order_id, procedure_id, procedure_code, procedure_name, modality, contrast, priority,
                    status, refused_reason, ordered_at, ordered_by, ordered_by_name, clinical_question)
                VALUES (:id, :org, :facility, :patient, :encounter, :clinical, :procedure, :code, :name, :modality,
                    :contrast, :priority, :status, :refused, :at, :by, :byName, :question)
                ON CONFLICT (clinical_order_id) DO NOTHING""",
                new MapSqlParameterSource("id", id).addValue("org", in.organizationId())
                        .addValue("facility", in.facilityId()).addValue("patient", in.patientId())
                        .addValue("encounter", in.encounterId()).addValue("clinical", in.clinicalOrderId())
                        .addValue("procedure", procedureId).addValue("code", in.procedureCode())
                        .addValue("name", name).addValue("modality", modality).addValue("contrast", contrast)
                        .addValue("priority", in.priority()).addValue("status", status)
                        .addValue("refused", refusedReason).addValue("at", Timestamp.from(in.orderedAt()))
                        .addValue("by", in.orderedBy()).addValue("byName", in.orderedByName())
                        .addValue("question", in.clinicalQuestion())) == 1;
    }

    public Optional<ExamRow> find(UUID org, UUID facility, UUID id) {
        return exams("e.id = :id", "e.id", scope(org, facility).addValue("id", id)).stream().findFirst();
    }

    public Optional<ExamRow> lock(UUID org, UUID facility, UUID id) {
        return jdbc.query("SELECT e.* FROM imaging_exams e WHERE e.organization_id = :org "
                        + "AND e.facility_id = :facility AND e.id = :id FOR UPDATE",
                scope(org, facility).addValue("id", id), (rs, i) -> exam(rs)).stream().findFirst();
    }

    public List<ExamRow> byEncounter(UUID org, UUID facility, UUID encounterId) {
        return exams("e.encounter_id = :e", "e.ordered_at", scope(org, facility).addValue("e", encounterId));
    }

    public List<ExamRow> byPatient(UUID org, UUID facility, UUID patientId, int limit) {
        return exams("e.patient_id = :p", "e.ordered_at DESC LIMIT " + limit,
                scope(org, facility).addValue("p", patientId));
    }

    /** Exams at one step of the work. Reported ones are the latest first; the rest the most urgent first. */
    public List<ExamRow> worklist(UUID org, UUID facility, String stage, Instant since, int limit) {
        String where = switch (stage) {
            case "requested" -> "e.status = 'REQUESTED'";
            case "scheduled" -> "e.status IN ('SCHEDULED', 'ARRIVED')";
            case "in-progress" -> "e.status = 'IN_PROGRESS'";
            case "to-report" -> "e.status = 'COMPLETED'";
            case "reported" -> "e.status = 'REPORTED' AND e.completed_at >= :since";
            default -> throw new IllegalArgumentException(stage);
        };
        String order = switch (stage) {
            case "scheduled" -> "e.scheduled_at, " + PRIORITY_ORDER;
            case "reported" -> "e.completed_at DESC";
            default -> PRIORITY_ORDER;
        };
        return exams(where, order + " LIMIT " + limit, scope(org, facility)
                .addValue("since", since == null ? null : Timestamp.from(since)));
    }

    public int nextAccession(UUID facility, int year) {
        return jdbc.queryForObject("""
                INSERT INTO imaging_accession_counters (facility_id, year, last_value) VALUES (:f, :y, 1)
                ON CONFLICT (facility_id, year) DO UPDATE SET last_value = imaging_accession_counters.last_value + 1
                RETURNING last_value""", new MapSqlParameterSource("f", facility).addValue("y", year), Integer.class);
    }

    public void schedule(UUID id, String accession, Instant at, String room, String stationAet, String pacsPatientId,
                         UUID by, String byName) {
        jdbc.update("""
                UPDATE imaging_exams SET status = 'SCHEDULED', accession_number = :acc, scheduled_at = :at,
                    room = :room, station_aet = :station, pacs_patient_id = :pid, scheduled_by = :by,
                    scheduled_by_name = :name WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("acc", accession).addValue("at", Timestamp.from(at))
                        .addValue("room", room).addValue("station", stationAet).addValue("pid", pacsPatientId)
                        .addValue("by", by).addValue("name", byName));
    }

    /** What became of the worklist entry: SENT with its id, FAILED with the reason, or REMOVED. */
    public void worklist(UUID id, String worklistId, String status, String error) {
        jdbc.update("UPDATE imaging_exams SET worklist_id = :wl, worklist_status = :s, worklist_error = :e "
                        + "WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("wl", worklistId).addValue("s", status)
                        .addValue("e", error == null ? null : error.substring(0, Math.min(500, error.length()))));
    }

    /** The study the images arrived in, or why none was attached. */
    public void images(UUID id, String studyUid, Integer series, Integer images, String issue, Instant at) {
        jdbc.update("""
                UPDATE imaging_exams SET study_instance_uid = COALESCE(CAST(:uid AS VARCHAR), study_instance_uid),
                    series_count = COALESCE(:series, series_count), image_count = COALESCE(:images, image_count),
                    images_found_at = CASE WHEN CAST(:uid AS VARCHAR) IS NULL THEN images_found_at ELSE :at END,
                    image_issue = :issue, images_checked_at = :at WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("uid", studyUid).addValue("series", series)
                        .addValue("images", images).addValue("issue", issue).addValue("at", Timestamp.from(at)));
    }

    /** Moves an exam to its next step, recording who and when in that step's columns. */
    public void step(UUID id, String status, String column, UUID by, String byName, Instant at) {
        if (!List.of("arrived", "started", "completed").contains(column)) {
            throw new IllegalArgumentException(column);
        }
        jdbc.update("UPDATE imaging_exams SET status = :status, " + column + "_at = :at, " + column + "_by = :by, "
                        + column + "_by_name = :name WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("status", status).addValue("at", Timestamp.from(at))
                        .addValue("by", by).addValue("name", byName));
    }

    public void cancel(UUID id, String reason, UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE imaging_exams SET status = 'CANCELLED', cancelled_at = :at, cancelled_by = :by,
                    cancelled_by_name = :name, cancelled_reason = :reason WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("reason", reason).addValue("at", Timestamp.from(at))
                        .addValue("by", by).addValue("name", byName));
    }

    public void setStatus(UUID id, String status) {
        jdbc.update("UPDATE imaging_exams SET status = :s WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("s", status));
    }

    public void review(UUID id, UUID by, String byName, Instant at) {
        jdbc.update("UPDATE imaging_exams SET reviewed_at = :at, reviewed_by = :by, reviewed_by_name = :name "
                        + "WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("at", Timestamp.from(at)).addValue("by", by)
                        .addValue("name", byName));
    }

    // Contrast

    public void insertContrast(UUID id, UUID exam, ContrastRequest r, Instant givenAt, UUID by, String byName) {
        jdbc.update("""
                INSERT INTO imaging_contrast (id, exam_id, agent, dose, unit, route, reaction, reaction_notes,
                    given_at, recorded_by, recorded_by_name)
                VALUES (:id, :exam, :agent, :dose, :unit, :route, :reaction, :notes, :at, :by, :name)""",
                new MapSqlParameterSource("id", id).addValue("exam", exam).addValue("agent", r.agent().strip())
                        .addValue("dose", r.dose()).addValue("unit", r.unit().strip())
                        .addValue("route", r.route().strip()).addValue("reaction", r.reaction())
                        .addValue("notes", r.reactionNotes() == null || r.reactionNotes().isBlank()
                                ? null : r.reactionNotes().strip())
                        .addValue("at", Timestamp.from(givenAt)).addValue("by", by).addValue("name", byName));
    }

    public boolean contrastGiven(UUID exam) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM imaging_contrast WHERE exam_id = :e)",
                new MapSqlParameterSource("e", exam), Boolean.class));
    }

    public Map<UUID, List<ContrastView>> contrast(Collection<UUID> exams) {
        Map<UUID, List<ContrastView>> out = new HashMap<>();
        if (exams.isEmpty()) {
            return out;
        }
        jdbc.query("SELECT * FROM imaging_contrast WHERE exam_id IN (:ids) ORDER BY given_at",
                new MapSqlParameterSource("ids", exams), rs -> {
                    out.computeIfAbsent(rs.getObject("exam_id", UUID.class), k -> new ArrayList<>()).add(
                            new ContrastView(rs.getObject("id", UUID.class), rs.getString("agent"),
                                    rs.getBigDecimal("dose"), rs.getString("unit"), rs.getString("route"),
                                    rs.getString("reaction"), rs.getString("reaction_notes"),
                                    rs.getTimestamp("given_at").toInstant(), rs.getString("recorded_by_name")));
                });
        return out;
    }

    // Reports

    public Optional<ReportRow> report(UUID exam) {
        return jdbc.query("SELECT id, kind, status, version, author_id FROM imaging_reports "
                        + "WHERE exam_id = :e AND kind = 'REPORT' FOR UPDATE",
                new MapSqlParameterSource("e", exam), (rs, i) -> new ReportRow(rs.getObject("id", UUID.class),
                        rs.getString("kind"), rs.getString("status"), rs.getLong("version"),
                        rs.getObject("author_id", UUID.class))).stream().findFirst();
    }

    public void insertReport(UUID id, UUID exam, String kind, String findings, String impression, String status,
                             UUID by, String byName, Instant at) {
        jdbc.update("""
                INSERT INTO imaging_reports (id, exam_id, kind, findings, impression, status, author_id, author_name,
                    created_at, updated_at, signed_at, version)
                VALUES (:id, :exam, :kind, :findings, :impression, :status, :by, :name, :at, :at, :signed, 0)""",
                new MapSqlParameterSource("id", id).addValue("exam", exam).addValue("kind", kind)
                        .addValue("findings", findings).addValue("impression", impression).addValue("status", status)
                        .addValue("by", by).addValue("name", byName).addValue("at", Timestamp.from(at))
                        .addValue("signed", status.equals("SIGNED") ? Timestamp.from(at) : null));
    }

    /** False when the draft is signed, or changed since the given version. */
    public boolean updateDraft(UUID id, String findings, String impression, long fromVersion, UUID by, String byName,
                               Instant at) {
        return jdbc.update("""
                UPDATE imaging_reports SET findings = :findings, impression = :impression, author_id = :by,
                    author_name = :name, updated_at = :at, version = version + 1
                WHERE id = :id AND status = 'DRAFT' AND version = :version""",
                new MapSqlParameterSource("id", id).addValue("findings", findings).addValue("impression", impression)
                        .addValue("version", fromVersion).addValue("by", by).addValue("name", byName)
                        .addValue("at", Timestamp.from(at))) == 1;
    }

    public void sign(UUID id, UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE imaging_reports SET status = 'SIGNED', signed_at = :at, author_id = :by, author_name = :name,
                    updated_at = :at, version = version + 1 WHERE id = :id AND status = 'DRAFT'""",
                new MapSqlParameterSource("id", id).addValue("by", by).addValue("name", byName)
                        .addValue("at", Timestamp.from(at)));
    }

    /** Reports and addenda for each exam, in order written. Drafts only when asked for. */
    public Map<UUID, List<ReportView>> reports(Collection<UUID> exams, boolean withDrafts) {
        Map<UUID, List<ReportView>> out = new HashMap<>();
        if (exams.isEmpty()) {
            return out;
        }
        jdbc.query("SELECT * FROM imaging_reports WHERE exam_id IN (:ids)" + (withDrafts ? "" : " AND status = 'SIGNED'")
                        + " ORDER BY CASE kind WHEN 'REPORT' THEN 0 ELSE 1 END, created_at",
                new MapSqlParameterSource("ids", exams), rs -> {
                    Timestamp signed = rs.getTimestamp("signed_at");
                    out.computeIfAbsent(rs.getObject("exam_id", UUID.class), k -> new ArrayList<>()).add(
                            new ReportView(rs.getObject("id", UUID.class), rs.getString("kind"),
                                    rs.getString("findings"), rs.getString("impression"), rs.getString("status"),
                                    rs.getString("author_name"), rs.getTimestamp("updated_at").toInstant(),
                                    signed == null ? null : signed.toInstant(), rs.getLong("version")));
                });
        return out;
    }

    public Instant lastSignedAt(UUID exam) {
        Timestamp t = jdbc.queryForObject("SELECT max(signed_at) FROM imaging_reports WHERE exam_id = :e",
                new MapSqlParameterSource("e", exam), Timestamp.class);
        return t == null ? null : t.toInstant();
    }

    // ---------------------------------------------------------------------------------------------

    private List<ExamRow> exams(String where, String orderAndLimit, MapSqlParameterSource params) {
        return jdbc.query("SELECT e.* FROM imaging_exams e WHERE e.organization_id = :org "
                + "AND e.facility_id = :facility AND " + where + " ORDER BY " + orderAndLimit, params, (rs, i) -> exam(rs));
    }

    private static MapSqlParameterSource scope(UUID org, UUID facility) {
        return new MapSqlParameterSource("org", org).addValue("facility", facility);
    }

    private static ExamRow exam(ResultSet rs) throws SQLException {
        return new ExamRow(rs.getObject("id", UUID.class), rs.getObject("clinical_order_id", UUID.class),
                rs.getObject("organization_id", UUID.class), rs.getObject("facility_id", UUID.class),
                rs.getObject("patient_id", UUID.class), rs.getObject("encounter_id", UUID.class),
                rs.getObject("procedure_id", UUID.class), rs.getString("procedure_code"),
                rs.getString("procedure_name"), rs.getString("modality"), rs.getString("contrast"),
                rs.getString("priority"), rs.getString("status"), rs.getString("refused_reason"),
                instant(rs, "ordered_at"), rs.getObject("ordered_by", UUID.class), rs.getString("ordered_by_name"),
                rs.getString("accession_number"), instant(rs, "scheduled_at"), rs.getString("room"),
                rs.getString("scheduled_by_name"), instant(rs, "arrived_at"), rs.getString("arrived_by_name"),
                instant(rs, "started_at"), rs.getString("started_by_name"), instant(rs, "completed_at"),
                rs.getString("completed_by_name"), rs.getString("study_instance_uid"),
                (Integer) rs.getObject("series_count"), (Integer) rs.getObject("image_count"),
                instant(rs, "cancelled_at"), rs.getString("cancelled_reason"), instant(rs, "reviewed_at"),
                rs.getString("reviewed_by_name"), rs.getString("pacs_patient_id"), rs.getString("station_aet"),
                rs.getString("worklist_id"), rs.getString("worklist_status"), rs.getString("worklist_error"),
                rs.getString("image_issue"), instant(rs, "images_checked_at"), rs.getString("clinical_question"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
