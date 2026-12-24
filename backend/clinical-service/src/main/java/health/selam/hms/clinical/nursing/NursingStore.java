package health.selam.hms.clinical.nursing;

import health.selam.hms.clinical.nursing.NursingDtos.AdministrationView;
import health.selam.hms.clinical.nursing.NursingDtos.Inpatient;
import health.selam.hms.clinical.nursing.NursingDtos.ObservationView;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class NursingStore {

    /** A live stay here: admitted, at this facility. */
    public record Stay(UUID admissionId, Instant startedAt) {}

    /** A medication order, with what the formulary copy says of the medicine. */
    public record MedicationOrder(UUID id, UUID patientId, UUID encounterId, String code, String name, String dose,
                                  String route, String frequency, Integer durationDays, String instructions,
                                  String priority, String status, String orderedByName, Instant orderedAt,
                                  boolean controlled, String drugClass) {

        /** Still to be given: not stopped, and within its course. */
        public boolean activeAt(Instant now) {
            return ("PLACED".equals(status) || "IN_PROGRESS".equals(status))
                    && (durationDays == null || orderedAt.plusSeconds(durationDays * 86_400L).isAfter(now));
        }
    }

    private final NamedParameterJdbcTemplate jdbc;

    public NursingStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Stay> liveStay(UUID org, UUID facility, UUID patient) {
        return jdbc.query("""
                SELECT admission_id, started_at FROM patient_stays
                 WHERE organization_id = :org AND facility_id = :facility AND patient_id = :patient
                   AND status = 'ADMITTED'
                 ORDER BY started_at DESC LIMIT 1""",
                new MapSqlParameterSource("org", org).addValue("facility", facility).addValue("patient", patient),
                (rs, i) -> new Stay(rs.getObject("admission_id", UUID.class), instant(rs, "started_at")))
                .stream().findFirst();
    }

    // ----- observations

    public void insertObservation(UUID id, UUID org, UUID facility, UUID patient, UUID admission,
                                  NursingDtos.ObservationRequest r, EarlyWarning.Result ews, UUID by, String byName,
                                  Instant at) {
        jdbc.update("""
                INSERT INTO nursing_observations (id, organization_id, facility_id, patient_id, admission_id,
                    observed_at, respiratory_rate, oxygen_saturation, on_oxygen, systolic_bp, diastolic_bp, heart_rate,
                    consciousness, temperature, pain_score, note, score, risk, recorded_by, recorded_by_name,
                    recorded_at)
                VALUES (:id, :org, :facility, :patient, :admission, :observed, :rr, :spo2, :o2, :sbp, :dbp, :hr,
                    :avpu, :temp, :pain, :note, :score, :risk, :by, :byName, :at)""",
                new MapSqlParameterSource("id", id).addValue("org", org).addValue("facility", facility)
                        .addValue("patient", patient).addValue("admission", admission)
                        .addValue("observed", Timestamp.from(r.observedAt())).addValue("rr", r.respiratoryRate())
                        .addValue("spo2", r.oxygenSaturation()).addValue("o2", r.onOxygen())
                        .addValue("sbp", r.systolicBp()).addValue("dbp", r.diastolicBp())
                        .addValue("hr", r.heartRate()).addValue("avpu", r.consciousness())
                        .addValue("temp", r.temperature()).addValue("pain", r.painScore())
                        .addValue("note", blank(r.note())).addValue("score", ews.score())
                        .addValue("risk", ews.risk().name()).addValue("by", by).addValue("byName", byName)
                        .addValue("at", Timestamp.from(at)));
    }

    public List<ObservationView> observations(UUID org, UUID facility, UUID patient, Instant since) {
        return jdbc.query("""
                SELECT * FROM nursing_observations
                 WHERE organization_id = :org AND facility_id = :facility AND patient_id = :patient
                   AND observed_at >= :since
                 ORDER BY observed_at DESC, recorded_at DESC""",
                new MapSqlParameterSource("org", org).addValue("facility", facility).addValue("patient", patient)
                        .addValue("since", Timestamp.from(since)), OBSERVATION);
    }

    public Optional<ObservationView> observation(UUID org, UUID facility, UUID id) {
        return jdbc.query("""
                SELECT * FROM nursing_observations
                 WHERE organization_id = :org AND facility_id = :facility AND id = :id FOR UPDATE""",
                new MapSqlParameterSource("org", org).addValue("facility", facility).addValue("id", id), OBSERVATION)
                .stream().findFirst();
    }

    public void observationInError(UUID id, String reason, UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE nursing_observations SET error_reason = :reason, error_marked_by = :by,
                       error_marked_by_name = :byName, error_marked_at = :at WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("reason", reason).addValue("by", by)
                        .addValue("byName", byName).addValue("at", Timestamp.from(at)));
    }

    // ----- medication orders and administrations

    public List<MedicationOrder> medicationOrders(UUID org, UUID facility, UUID patient, Instant since) {
        return jdbc.query(ORDER_SQL + """
                 WHERE o.organization_id = :org AND o.facility_id = :facility AND o.patient_id = :patient
                   AND o.order_type = 'MEDICATION' AND o.ordered_at >= :since
                 ORDER BY o.ordered_at""",
                new MapSqlParameterSource("org", org).addValue("facility", facility).addValue("patient", patient)
                        .addValue("since", Timestamp.from(since)), ORDER);
    }

    public Optional<MedicationOrder> lockOrder(UUID org, UUID facility, UUID orderId) {
        return jdbc.query(ORDER_SQL + """
                 WHERE o.organization_id = :org AND o.facility_id = :facility AND o.id = :id
                   AND o.order_type = 'MEDICATION'
                 FOR UPDATE OF o""",
                new MapSqlParameterSource("org", org).addValue("facility", facility).addValue("id", orderId), ORDER)
                .stream().findFirst();
    }

    public Optional<AdministrationView> byKey(UUID org, String key) {
        return jdbc.query("SELECT * FROM medication_administrations WHERE organization_id = :org "
                        + "AND idempotency_key = :key",
                new MapSqlParameterSource("org", org).addValue("key", key), ADMINISTRATION).stream().findFirst();
    }

    public Optional<UUID> keyOwner(UUID org, String key) {
        return jdbc.queryForList("SELECT recorded_by FROM medication_administrations WHERE organization_id = :org "
                        + "AND idempotency_key = :key",
                new MapSqlParameterSource("org", org).addValue("key", key), UUID.class).stream().findFirst();
    }

    /** The latest dose given against the order, not marked in error. */
    public Optional<Instant> lastGiven(UUID orderId) {
        return jdbc.queryForList("""
                SELECT max(administered_at) FROM medication_administrations
                 WHERE order_id = :order AND outcome = 'GIVEN' AND error_marked_at IS NULL""",
                new MapSqlParameterSource("order", orderId), Timestamp.class).stream()
                .filter(java.util.Objects::nonNull).map(Timestamp::toInstant).findFirst();
    }

    public void insertAdministration(UUID id, UUID org, UUID facility, UUID patient, UUID admission,
                                     MedicationOrder order, NursingDtos.AdministrationRequest r, String status,
                                     UUID by, String byName, Instant at) {
        boolean given = "GIVEN".equals(r.outcome());
        jdbc.update("""
                INSERT INTO medication_administrations (id, organization_id, facility_id, patient_id, admission_id,
                    order_id, idempotency_key, outcome, status, dose_given, route, administered_at, not_given_reason,
                    note, allergy_override, repeat_reason, controlled, recorded_by, recorded_by_name, recorded_at)
                VALUES (:id, :org, :facility, :patient, :admission, :order, :key, :outcome, :status, :dose, :route,
                    :administered, :notGiven, :note, :allergy, :repeat, :controlled, :by, :byName, :at)""",
                new MapSqlParameterSource("id", id).addValue("org", org).addValue("facility", facility)
                        .addValue("patient", patient).addValue("admission", admission).addValue("order", order.id())
                        .addValue("key", r.idempotencyKey()).addValue("outcome", r.outcome())
                        .addValue("status", status)
                        .addValue("dose", given ? (blank(r.doseGiven()) == null ? order.dose() : r.doseGiven().trim()) : null)
                        .addValue("route", given ? (blank(r.route()) == null ? order.route() : r.route().trim()) : null)
                        .addValue("administered", Timestamp.from(r.administeredAt()))
                        .addValue("notGiven", given ? null : r.notGivenReason()).addValue("note", blank(r.note()))
                        .addValue("allergy", given ? blank(r.allergyOverride()) : null)
                        .addValue("repeat", given ? blank(r.repeatReason()) : null)
                        .addValue("controlled", order.controlled()).addValue("by", by).addValue("byName", byName)
                        .addValue("at", Timestamp.from(at)));
    }

    public List<AdministrationView> administrations(UUID orderId) {
        return jdbc.query("SELECT * FROM medication_administrations WHERE order_id = :order "
                + "ORDER BY administered_at DESC, recorded_at DESC", new MapSqlParameterSource("order", orderId),
                ADMINISTRATION);
    }

    public record Locked(AdministrationView view, UUID recordedBy, UUID orderId) {}

    public Optional<Locked> lockAdministration(UUID org, UUID facility, UUID id) {
        return jdbc.query("""
                SELECT * FROM medication_administrations
                 WHERE organization_id = :org AND facility_id = :facility AND id = :id FOR UPDATE""",
                new MapSqlParameterSource("org", org).addValue("facility", facility).addValue("id", id),
                (rs, i) -> new Locked(ADMINISTRATION.mapRow(rs, i), rs.getObject("recorded_by", UUID.class),
                        rs.getObject("order_id", UUID.class))).stream().findFirst();
    }

    public UUID patientOf(UUID administrationId) {
        return jdbc.queryForObject("SELECT patient_id FROM medication_administrations WHERE id = :id",
                new MapSqlParameterSource("id", administrationId), UUID.class);
    }

    public void witness(UUID id, UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE medication_administrations SET status = 'WITNESSED', witnessed_by = :by,
                       witnessed_by_name = :byName, witnessed_at = :at WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("by", by).addValue("byName", byName)
                        .addValue("at", Timestamp.from(at)));
    }

    public void administrationInError(UUID id, String reason, UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE medication_administrations SET error_reason = :reason, error_marked_by = :by,
                       error_marked_by_name = :byName, error_marked_at = :at WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("reason", reason).addValue("by", by)
                        .addValue("byName", byName).addValue("at", Timestamp.from(at)));
    }

    public Optional<AdministrationView> administration(UUID id) {
        return jdbc.query("SELECT * FROM medication_administrations WHERE id = :id",
                new MapSqlParameterSource("id", id), ADMINISTRATION).stream().findFirst();
    }

    // ----- the station

    public List<Inpatient> inpatients(UUID org, UUID facility, Instant now) {
        return jdbc.query("""
                SELECT s.patient_id, s.admission_id, s.started_at, o.score, o.risk, o.observed_at,
                       (SELECT count(*) FROM clinical_orders c
                         WHERE c.organization_id = s.organization_id AND c.facility_id = s.facility_id
                           AND c.patient_id = s.patient_id AND c.order_type = 'MEDICATION'
                           AND c.status IN ('PLACED', 'IN_PROGRESS') AND c.ordered_at >= s.started_at
                           AND (c.duration_days IS NULL OR c.ordered_at + c.duration_days * interval '1 day' > :now))
                           AS medicines
                  FROM patient_stays s
                  LEFT JOIN LATERAL (
                       SELECT score, risk, observed_at FROM nursing_observations n
                        WHERE n.organization_id = s.organization_id AND n.facility_id = s.facility_id
                          AND n.patient_id = s.patient_id AND n.error_marked_at IS NULL
                          AND n.observed_at >= s.started_at
                        ORDER BY n.observed_at DESC LIMIT 1) o ON true
                 WHERE s.organization_id = :org AND s.facility_id = :facility AND s.status = 'ADMITTED'
                 ORDER BY o.score DESC NULLS LAST, s.started_at""",
                new MapSqlParameterSource("org", org).addValue("facility", facility).addValue("now", Timestamp.from(now)),
                (rs, i) -> new Inpatient(rs.getObject("patient_id", UUID.class),
                        rs.getObject("admission_id", UUID.class), instant(rs, "started_at"),
                        (Integer) rs.getObject("score"), rs.getString("risk"), instant(rs, "observed_at"),
                        rs.getInt("medicines")));
    }

    // ----- mapping

    private static final String ORDER_SQL = """
            SELECT o.id, o.patient_id, o.encounter_id, o.item_code, o.item_name, o.dose, o.route, o.frequency,
                   o.duration_days, o.instructions, o.priority, o.status, o.ordered_by_name, o.ordered_at,
                   coalesce(m.controlled, false) AS controlled, m.drug_class
              FROM clinical_orders o
              LEFT JOIN medicine_reference m ON m.organization_id = o.organization_id AND m.code = o.item_code
            """;

    private static final RowMapper<MedicationOrder> ORDER = (rs, i) -> new MedicationOrder(
            rs.getObject("id", UUID.class), rs.getObject("patient_id", UUID.class),
            rs.getObject("encounter_id", UUID.class), rs.getString("item_code"), rs.getString("item_name"),
            rs.getString("dose"), rs.getString("route"), rs.getString("frequency"),
            (Integer) rs.getObject("duration_days"), rs.getString("instructions"), rs.getString("priority"),
            rs.getString("status"), rs.getString("ordered_by_name"), instant(rs, "ordered_at"),
            rs.getBoolean("controlled"), rs.getString("drug_class"));

    private static final RowMapper<ObservationView> OBSERVATION = (rs, i) -> new ObservationView(
            rs.getObject("id", UUID.class), rs.getObject("patient_id", UUID.class),
            rs.getObject("admission_id", UUID.class), instant(rs, "observed_at"),
            (Integer) rs.getObject("respiratory_rate"), (Integer) rs.getObject("oxygen_saturation"),
            (Boolean) rs.getObject("on_oxygen"), (Integer) rs.getObject("systolic_bp"),
            (Integer) rs.getObject("diastolic_bp"), (Integer) rs.getObject("heart_rate"),
            rs.getString("consciousness"), (BigDecimal) rs.getObject("temperature"),
            (Integer) rs.getObject("pain_score"), rs.getString("note"), (Integer) rs.getObject("score"),
            rs.getString("risk"), rs.getString("recorded_by_name"), instant(rs, "recorded_at"),
            rs.getString("error_reason"), rs.getString("error_marked_by_name"), instant(rs, "error_marked_at"));

    private static final RowMapper<AdministrationView> ADMINISTRATION = (rs, i) -> new AdministrationView(
            rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class), rs.getString("outcome"),
            rs.getString("status"), rs.getString("dose_given"), rs.getString("route"),
            instant(rs, "administered_at"), rs.getString("not_given_reason"), rs.getString("note"),
            rs.getString("allergy_override"), rs.getString("repeat_reason"), rs.getBoolean("controlled"),
            rs.getString("recorded_by_name"), instant(rs, "recorded_at"), rs.getString("witnessed_by_name"),
            instant(rs, "witnessed_at"), rs.getString("error_reason"), rs.getString("error_marked_by_name"),
            instant(rs, "error_marked_at"));

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
