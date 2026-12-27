package health.selam.hms.laboratory.orders;

import health.selam.hms.laboratory.orders.LabDtos.ResultView;
import health.selam.hms.laboratory.orders.LabDtos.SampleView;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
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

/** Orders, specimens and results, in SQL. Every read is scoped to an organisation and a facility. */
@Repository
public class LabStore {

    public record OrderRow(UUID id, UUID clinicalOrderId, UUID organizationId, UUID facilityId, UUID patientId,
                           UUID encounterId, UUID testId, String testCode, String testName, String specimenType,
                           String priority, String status, String refusedReason, Instant orderedAt,
                           UUID orderingClinicianId, String orderingClinicianName, Instant releasedAt,
                           UUID reviewedBy, String reviewedByName, Instant reviewedAt, String clinicalIndication,
                           String instructions) {

        public boolean awaitingReview() {
            return releasedAt != null && (reviewedAt == null || reviewedAt.isBefore(releasedAt));
        }
    }

    public record SampleRow(UUID id, UUID orderId, String barcode, String status) {}

    public record ResultRow(UUID id, UUID entryId, String analyteCode, String flag, String status, UUID enteredBy,
                            Instant criticalCalledAt, Instant verifiedAt) {}

    public record NewResult(UUID id, UUID orderId, UUID organizationId, UUID entryId, int position, String analyteCode,
                            String analyteName, BigDecimal numericValue, String textValue, String unit,
                            BigDecimal referenceLow, BigDecimal referenceHigh, BigDecimal panicLow,
                            BigDecimal panicHigh, String rangeLabel, String flag, UUID enteredBy,
                            String enteredByName, Instant enteredAt, String amendmentReason, UUID analyserReadingId,
                            String analyserName) {}

    private static final String PRIORITY_ORDER =
            "CASE o.priority WHEN 'STAT' THEN 0 WHEN 'URGENT' THEN 1 ELSE 2 END, o.ordered_at";

    private final NamedParameterJdbcTemplate jdbc;

    public LabStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** False when the clinical order has already arrived: events can be delivered twice. */
    public boolean insertOrder(UUID id, LabDtos.IncomingOrder in, UUID testId, String testCode, String testName,
                               String specimenType, String status, String refusedReason) {
        return jdbc.update("""
                INSERT INTO lab_orders (id, organization_id, facility_id, patient_id, encounter_id, clinical_order_id,
                    ordering_clinician_id, ordering_clinician_name, panel_code, panel_name, test_id, specimen_type,
                    priority, status, refused_reason, ordered_at, clinical_indication, instructions)
                VALUES (:id, :org, :facility, :patient, :encounter, :clinical, :by, :byName, :code, :name, :test,
                    :specimen, :priority, :status, :refused, :at, :indication, :instructions)
                ON CONFLICT (clinical_order_id) WHERE clinical_order_id IS NOT NULL DO NOTHING""",
                new MapSqlParameterSource("id", id).addValue("org", in.organizationId())
                        .addValue("facility", in.facilityId()).addValue("patient", in.patientId())
                        .addValue("encounter", in.encounterId()).addValue("clinical", in.clinicalOrderId())
                        .addValue("by", in.orderedBy()).addValue("byName", in.orderedByName())
                        .addValue("code", testCode).addValue("name", testName).addValue("test", testId)
                        .addValue("specimen", specimenType).addValue("priority", in.priority())
                        .addValue("status", status).addValue("refused", refusedReason)
                        .addValue("indication", in.clinicalIndication()).addValue("instructions", in.instructions())
                        .addValue("at", Timestamp.from(in.orderedAt()))) == 1;
    }

    public Optional<OrderRow> find(UUID org, UUID facility, UUID id) {
        return orders("o.organization_id = :org AND o.facility_id = :facility AND o.id = :id", "o.id",
                scope(org, facility).addValue("id", id)).stream().findFirst();
    }

    public Optional<OrderRow> lock(UUID org, UUID facility, UUID id) {
        return jdbc.query("SELECT o.* FROM lab_orders o WHERE o.organization_id = :org AND o.facility_id = :facility "
                        + "AND o.id = :id FOR UPDATE", scope(org, facility).addValue("id", id), (rs, i) -> order(rs))
                .stream().findFirst();
    }

    public Optional<OrderRow> byClinicalOrder(UUID clinicalOrderId) {
        return orders("o.clinical_order_id = :id", "o.id", new MapSqlParameterSource("id", clinicalOrderId))
                .stream().findFirst();
    }

    public List<OrderRow> byEncounter(UUID org, UUID facility, UUID encounterId) {
        return orders("o.organization_id = :org AND o.facility_id = :facility AND o.encounter_id = :e",
                "o.ordered_at", scope(org, facility).addValue("e", encounterId));
    }

    public List<OrderRow> byPatient(UUID org, UUID facility, UUID patientId, int limit) {
        return orders("o.organization_id = :org AND o.facility_id = :facility AND o.patient_id = :p",
                "o.ordered_at DESC LIMIT " + limit, scope(org, facility).addValue("p", patientId));
    }

    /** Orders at one step of the work, most urgent first. */
    public List<OrderRow> worklist(UUID org, UUID facility, String stage, Instant releasedSince, int limit) {
        String where = switch (stage) {
            case "collect" -> "o.status = 'AWAITING_COLLECTION'";
            case "receive" -> "o.status = 'COLLECTED'";
            case "enter" -> "o.status = 'RECEIVED'";
            case "verify" -> "EXISTS (SELECT 1 FROM lab_results r WHERE r.lab_order_id = o.id AND r.status = 'ENTERED')";
            case "released" -> "o.status = 'RELEASED' AND o.released_at >= :since";
            default -> throw new IllegalArgumentException(stage);
        };
        String order = stage.equals("released") ? "o.released_at DESC" : PRIORITY_ORDER;
        return orders("o.organization_id = :org AND o.facility_id = :facility AND " + where,
                order + " LIMIT " + limit, scope(org, facility).addValue("since",
                        releasedSince == null ? null : Timestamp.from(releasedSince)));
    }

    /** Released results of one doctor's orders, not reviewed since they were released or amended. */
    public List<OrderRow> toReview(UUID org, UUID facility, UUID clinicianId, int limit) {
        return orders("o.organization_id = :org AND o.facility_id = :facility AND o.ordering_clinician_id = :by "
                        + "AND o.released_at IS NOT NULL AND (o.reviewed_at IS NULL OR o.reviewed_at < o.released_at)",
                "CASE o.priority WHEN 'STAT' THEN 0 WHEN 'URGENT' THEN 1 ELSE 2 END, o.released_at LIMIT " + limit,
                scope(org, facility).addValue("by", clinicianId));
    }

    public void setStatus(UUID id, String status) {
        jdbc.update("UPDATE lab_orders SET status = :s WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("s", status));
    }

    public void release(UUID id, Instant at) {
        jdbc.update("UPDATE lab_orders SET status = 'RELEASED', released_at = :at WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("at", Timestamp.from(at)));
    }

    public void review(UUID id, UUID by, String name, Instant at) {
        jdbc.update("UPDATE lab_orders SET reviewed_by = :by, reviewed_by_name = :name, reviewed_at = :at WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("by", by).addValue("name", name)
                        .addValue("at", Timestamp.from(at)));
    }

    // Specimens

    /** The next number of the day for a facility's barcodes, taken under the row lock so none repeats. */
    public int nextBarcodeSequence(UUID facility, LocalDate day) {
        return jdbc.queryForObject("""
                INSERT INTO lab_barcode_counters (facility_id, day, last_value) VALUES (:f, :d, 1)
                ON CONFLICT (facility_id, day) DO UPDATE SET last_value = lab_barcode_counters.last_value + 1
                RETURNING last_value""", new MapSqlParameterSource("f", facility).addValue("d", day), Integer.class);
    }

    public void insertSample(UUID id, OrderRow o, String barcode, UUID by, String byName, Instant at,
                             String confirmedBy, String confirmedByName, String identityChecks) {
        jdbc.update("""
                INSERT INTO lab_samples (id, lab_order_id, organization_id, facility_id, barcode, sample_type,
                    collected_at, collected_by, collected_by_name, status, identity_confirmed_by,
                    identity_confirmed_by_name, identity_checks)
                VALUES (:id, :order, :org, :facility, :barcode, :type, :at, :by, :name, 'COLLECTED', :confirmedBy,
                    :confirmedByName, :checks)""",
                new MapSqlParameterSource("id", id).addValue("order", o.id()).addValue("org", o.organizationId())
                        .addValue("facility", o.facilityId()).addValue("barcode", barcode)
                        .addValue("type", o.specimenType()).addValue("at", Timestamp.from(at)).addValue("by", by)
                        .addValue("confirmedBy", confirmedBy).addValue("confirmedByName", confirmedByName)
                        .addValue("checks", identityChecks)
                        .addValue("name", byName));
    }

    public Optional<SampleRow> sampleByBarcode(UUID org, UUID facility, String barcode) {
        return jdbc.query("""
                SELECT id, lab_order_id, barcode, status FROM lab_samples
                WHERE organization_id = :org AND facility_id = :facility AND barcode = :barcode""",
                scope(org, facility).addValue("barcode", barcode), (rs, i) -> sample(rs)).stream().findFirst();
    }

    /** The specimen being worked on: collected or received, not rejected. */
    public Optional<SampleRow> currentSample(UUID orderId) {
        return jdbc.query("""
                SELECT id, lab_order_id, barcode, status FROM lab_samples
                WHERE lab_order_id = :order AND status IN ('COLLECTED', 'RECEIVED') FOR UPDATE""",
                new MapSqlParameterSource("order", orderId), (rs, i) -> sample(rs)).stream().findFirst();
    }

    public void receiveSample(UUID id, UUID by, String byName, Instant at, String condition, String note) {
        jdbc.update("""
                UPDATE lab_samples SET status = 'RECEIVED', received_at = :at, received_by = :by,
                    received_by_name = :name, condition = :condition, condition_note = :note WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("condition", condition).addValue("note", note)
                        .addValue("at", Timestamp.from(at)).addValue("by", by)
                        .addValue("name", byName));
    }

    public void rejectSample(UUID id, String reason, UUID by, Instant at) {
        jdbc.update("""
                UPDATE lab_samples SET status = 'REJECTED', rejection_reason = :reason, rejected_at = :at,
                    rejected_by = :by WHERE id = :id""",
                new MapSqlParameterSource("id", id).addValue("reason", reason).addValue("at", Timestamp.from(at))
                        .addValue("by", by));
    }

    public Map<UUID, List<SampleView>> samples(Collection<UUID> orderIds) {
        Map<UUID, List<SampleView>> out = new HashMap<>();
        if (orderIds.isEmpty()) {
            return out;
        }
        jdbc.query("SELECT * FROM lab_samples WHERE lab_order_id IN (:ids) ORDER BY collected_at",
                new MapSqlParameterSource("ids", orderIds), rs -> {
                    out.computeIfAbsent(rs.getObject("lab_order_id", UUID.class), k -> new ArrayList<>())
                            .add(new SampleView(rs.getObject("id", UUID.class), rs.getString("barcode"),
                                    rs.getString("sample_type"), rs.getString("status"), instant(rs, "collected_at"),
                                    rs.getString("collected_by_name"), instant(rs, "received_at"),
                                    rs.getString("received_by_name"), rs.getString("rejection_reason"),
                                    instant(rs, "rejected_at"), rs.getString("identity_confirmed_by"),
                                    rs.getString("identity_confirmed_by_name"), rs.getString("identity_checks"),
                                    rs.getString("condition"), rs.getString("condition_note")));
                });
        return out;
    }

    // Results

    public void insertResult(NewResult r) {
        jdbc.update("""
                INSERT INTO lab_results (id, lab_order_id, organization_id, entry_id, position, analyte_code,
                    analyte_name, numeric_value, text_value, unit, reference_low, reference_high, panic_low,
                    panic_high, range_label, abnormal_flag, status, entered_by, entered_by_name, entered_at,
                    amendment_reason, source, analyser_reading_id, analyser_name)
                VALUES (:id, :order, :org, :entry, :position, :code, :name, :numeric, :text, :unit, :low, :high,
                    :panicLow, :panicHigh, :label, :flag, 'ENTERED', :by, :byName, :at, :reason, :source, :reading, :analyser)""",
                new MapSqlParameterSource("id", r.id()).addValue("order", r.orderId())
                        .addValue("org", r.organizationId()).addValue("entry", r.entryId())
                        .addValue("position", r.position()).addValue("code", r.analyteCode())
                        .addValue("name", r.analyteName()).addValue("numeric", r.numericValue())
                        .addValue("text", r.textValue()).addValue("unit", r.unit())
                        .addValue("low", r.referenceLow()).addValue("high", r.referenceHigh())
                        .addValue("panicLow", r.panicLow()).addValue("panicHigh", r.panicHigh())
                        .addValue("label", r.rangeLabel()).addValue("flag", r.flag()).addValue("by", r.enteredBy())
                        .addValue("byName", r.enteredByName()).addValue("at", Timestamp.from(r.enteredAt()))
                        .addValue("reason", r.amendmentReason())
                        .addValue("source", r.analyserReadingId() == null ? "MANUAL" : "ANALYSER")
                        .addValue("reading", r.analyserReadingId()).addValue("analyser", r.analyserName()));
    }

    /** The rows still waiting for verification; they share one entry id. */
    public List<ResultRow> entered(UUID orderId) {
        return jdbc.query("""
                SELECT id, entry_id, analyte_code, abnormal_flag, status, entered_by, critical_called_at, verified_at
                FROM lab_results WHERE lab_order_id = :order AND status = 'ENTERED' ORDER BY position""",
                new MapSqlParameterSource("order", orderId), (rs, i) -> new ResultRow(rs.getObject("id", UUID.class),
                        rs.getObject("entry_id", UUID.class), rs.getString("analyte_code"),
                        rs.getString("abnormal_flag"), rs.getString("status"), rs.getObject("entered_by", UUID.class),
                        instant(rs, "critical_called_at"), instant(rs, "verified_at")));
    }

    public void supersede(UUID orderId, String status, Instant at) {
        jdbc.update("UPDATE lab_results SET status = 'SUPERSEDED', superseded_at = :at "
                        + "WHERE lab_order_id = :order AND status = :status",
                new MapSqlParameterSource("order", orderId).addValue("status", status).addValue("at", Timestamp.from(at)));
    }

    public int recordCriticalCall(UUID orderId, String calledTo, UUID by, Instant at) {
        return jdbc.update("""
                UPDATE lab_results SET critical_called_at = :at, critical_called_to = :to, critical_called_by = :by
                WHERE lab_order_id = :order AND status = 'ENTERED' AND abnormal_flag IN ('PANIC_LOW', 'PANIC_HIGH')""",
                new MapSqlParameterSource("order", orderId).addValue("to", calledTo).addValue("by", by)
                        .addValue("at", Timestamp.from(at)));
    }

    public void verifyEntered(UUID orderId, UUID by, String name, Instant at) {
        jdbc.update("""
                UPDATE lab_results SET status = 'VERIFIED', verified_by = :by, verified_by_name = :name, verified_at = :at
                WHERE lab_order_id = :order AND status = 'ENTERED'""",
                new MapSqlParameterSource("order", orderId).addValue("by", by).addValue("name", name)
                        .addValue("at", Timestamp.from(at)));
    }

    /** True when a released result of the order was later replaced by an amendment. */
    public boolean amended(UUID orderId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM lab_results WHERE lab_order_id = :order AND status = 'SUPERSEDED'
                    AND verified_at IS NOT NULL)""", new MapSqlParameterSource("order", orderId), Boolean.class));
    }

    /** The current rows of each order (verified and waiting), with superseded verified rows when asked. */
    public Map<UUID, List<ResultView>> results(Collection<UUID> orderIds, boolean includePending) {
        Map<UUID, List<ResultView>> out = new HashMap<>();
        if (orderIds.isEmpty()) {
            return out;
        }
        String statuses = includePending ? "('VERIFIED', 'ENTERED')" : "('VERIFIED')";
        jdbc.query("SELECT * FROM lab_results WHERE lab_order_id IN (:ids) AND status IN " + statuses
                        + " ORDER BY status DESC, position",
                new MapSqlParameterSource("ids", orderIds), rs -> {
                    out.computeIfAbsent(rs.getObject("lab_order_id", UUID.class), k -> new ArrayList<>())
                            .add(new ResultView(rs.getObject("id", UUID.class), rs.getObject("entry_id", UUID.class),
                                    rs.getString("analyte_code"), rs.getString("analyte_name"),
                                    plain(rs.getBigDecimal("numeric_value")), rs.getString("text_value"),
                                    rs.getString("unit"), plain(rs.getBigDecimal("reference_low")),
                                    plain(rs.getBigDecimal("reference_high")), rs.getString("range_label"),
                                    rs.getString("abnormal_flag"), rs.getString("status"),
                                    rs.getString("entered_by_name"), instant(rs, "entered_at"),
                                    rs.getString("verified_by_name"), instant(rs, "verified_at"),
                                    instant(rs, "critical_called_at"), rs.getString("critical_called_to"),
                                    rs.getString("amendment_reason"), rs.getString("source"),
                                    rs.getString("analyser_name"), rs.getObject("analyser_reading_id", UUID.class)));
                });
        return out;
    }

    private List<OrderRow> orders(String where, String orderBy, MapSqlParameterSource params) {
        return jdbc.query("SELECT o.* FROM lab_orders o WHERE " + where + " ORDER BY " + orderBy, params,
                (rs, i) -> order(rs));
    }

    private static OrderRow order(ResultSet rs) throws SQLException {
        return new OrderRow(rs.getObject("id", UUID.class), rs.getObject("clinical_order_id", UUID.class),
                rs.getObject("organization_id", UUID.class), rs.getObject("facility_id", UUID.class),
                rs.getObject("patient_id", UUID.class), rs.getObject("encounter_id", UUID.class),
                rs.getObject("test_id", UUID.class), rs.getString("panel_code"), rs.getString("panel_name"),
                rs.getString("specimen_type"), rs.getString("priority"), rs.getString("status"),
                rs.getString("refused_reason"), instant(rs, "ordered_at"),
                rs.getObject("ordering_clinician_id", UUID.class), rs.getString("ordering_clinician_name"),
                instant(rs, "released_at"), rs.getObject("reviewed_by", UUID.class),
                rs.getString("reviewed_by_name"), instant(rs, "reviewed_at"), rs.getString("clinical_indication"),
                rs.getString("instructions"));
    }

    private static SampleRow sample(ResultSet rs) throws SQLException {
        return new SampleRow(rs.getObject("id", UUID.class), rs.getObject("lab_order_id", UUID.class),
                rs.getString("barcode"), rs.getString("status"));
    }

    private static MapSqlParameterSource scope(UUID org, UUID facility) {
        return new MapSqlParameterSource("org", org).addValue("facility", facility);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    static BigDecimal plain(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
