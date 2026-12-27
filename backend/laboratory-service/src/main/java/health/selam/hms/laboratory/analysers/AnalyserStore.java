package health.selam.hms.laboratory.analysers;

import health.selam.hms.laboratory.analysers.AnalyserDtos.AnalyserRequest;
import health.selam.hms.laboratory.analysers.AnalyserDtos.AnalyserView;
import health.selam.hms.laboratory.analysers.AnalyserDtos.CodeView;
import health.selam.hms.laboratory.analysers.AnalyserDtos.RunView;
import health.selam.hms.laboratory.analysers.AnalyserDtos.SentReading;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AnalyserStore {

    public record Equipment(UUID id, UUID organizationId, UUID facilityId, String name, String address) {}

    public record MappedCode(String code, UUID testId, String analyteCode, String unit) {}

    /** One stored reading, with what its run says. runSeq orders runs as they arrived. */
    public record StoredReading(UUID id, UUID runId, long runSeq, UUID equipmentId, String analyserName,
                                String patientIds, Instant receivedAt, String code, String value, String unit,
                                String flags, boolean isFinal, Instant analysedAt) {}

    private final NamedParameterJdbcTemplate jdbc;

    public AnalyserStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // The register

    /** False when another analyser already has this sender and address. */
    public boolean insert(UUID id, UUID org, UUID facility, AnalyserRequest r, UUID by, Instant at) {
        return jdbc.update("""
                INSERT INTO lab_equipment (id, organization_id, facility_id, name, protocol, connection, status, sender,
                    updated_at, updated_by)
                VALUES (:id, :org, :facility, :name, :protocol, :address, :status, :sender, :at, :by)
                ON CONFLICT DO NOTHING""", params(id, org, facility, r, by, at)) == 1;
    }

    /** False when the analyser has changed since {@code version}. */
    public boolean update(UUID id, UUID org, UUID facility, AnalyserRequest r, UUID by, Instant at) {
        return jdbc.update("""
                UPDATE lab_equipment SET name = :name, protocol = :protocol, connection = :address, status = :status,
                    sender = :sender, version = version + 1, updated_at = :at, updated_by = :by
                WHERE id = :id AND organization_id = :org AND facility_id = :facility AND version = :version""",
                params(id, org, facility, r, by, at).addValue("version", r.version())) == 1;
    }

    public boolean senderTaken(UUID exceptId, String protocol, String sender, String address) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM lab_equipment WHERE id <> :id AND protocol = :protocol
                    AND sender = :sender AND COALESCE(connection, '') = :address)""",
                new MapSqlParameterSource("id", exceptId).addValue("protocol", protocol).addValue("sender", sender)
                        .addValue("address", address == null ? "" : address), Boolean.class));
    }

    public void replaceCodes(UUID equipmentId, UUID org, List<MappedCode> codes) {
        jdbc.update("DELETE FROM lab_analyser_codes WHERE equipment_id = :id", new MapSqlParameterSource("id", equipmentId));
        int position = 0;
        for (MappedCode c : codes) {
            jdbc.update("""
                    INSERT INTO lab_analyser_codes (id, equipment_id, organization_id, position, code, test_id,
                        analyte_code, unit)
                    VALUES (:id, :equipment, :org, :position, :code, :test, :analyte, :unit)""",
                    new MapSqlParameterSource("id", UUID.randomUUID()).addValue("equipment", equipmentId)
                            .addValue("org", org).addValue("position", position++).addValue("code", c.code())
                            .addValue("test", c.testId()).addValue("analyte", c.analyteCode())
                            .addValue("unit", c.unit()));
        }
    }

    public List<AnalyserView> all(UUID org, UUID facility) {
        Map<UUID, List<CodeView>> codes = new LinkedHashMap<>();
        jdbc.query("""
                SELECT c.*, t.code AS test_code, t.name AS test_name, a.name AS analyte_name
                FROM lab_analyser_codes c JOIN lab_equipment e ON e.id = c.equipment_id
                    JOIN lab_test_catalog t ON t.id = c.test_id
                    LEFT JOIN lab_analytes a ON a.test_id = c.test_id AND a.code = c.analyte_code
                WHERE e.organization_id = :org AND e.facility_id = :facility ORDER BY c.position""",
                scope(org, facility), rs -> {
                    codes.computeIfAbsent(rs.getObject("equipment_id", UUID.class), k -> new ArrayList<>())
                            .add(new CodeView(rs.getString("code"), rs.getString("test_code"), rs.getString("test_name"),
                                    rs.getString("analyte_code"), rs.getString("analyte_name"), rs.getString("unit")));
                });
        return jdbc.query("""
                SELECT * FROM lab_equipment WHERE organization_id = :org AND facility_id = :facility
                    AND sender IS NOT NULL ORDER BY name, id""", scope(org, facility), (rs, i) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    return new AnalyserView(id, rs.getString("name"), rs.getString("protocol"), rs.getString("sender"),
                            rs.getString("connection"), rs.getString("status").equals("ACTIVE"), rs.getLong("version"),
                            instant(rs, "last_message_at"), codes.getOrDefault(id, List.of()));
                });
    }

    // What arrives

    /** The analysers in use that call themselves this; more than one when they differ by address. */
    public List<Equipment> bySender(String protocol, String sender) {
        return jdbc.query("""
                SELECT * FROM lab_equipment WHERE protocol = :protocol AND sender = :sender AND status = 'ACTIVE'""",
                new MapSqlParameterSource("protocol", protocol).addValue("sender", sender),
                (rs, i) -> new Equipment(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                        rs.getObject("facility_id", UUID.class), rs.getString("name"), rs.getString("connection")));
    }

    public void heardFrom(UUID equipmentId, Instant at) {
        jdbc.update("UPDATE lab_equipment SET last_message_at = :at WHERE id = :id",
                new MapSqlParameterSource("id", equipmentId).addValue("at", Timestamp.from(at)));
    }

    public List<UUID> samples(UUID org, UUID facility, Collection<String> barcodes) {
        if (barcodes.isEmpty()) {
            return List.of();
        }
        return jdbc.queryForList("""
                SELECT id FROM lab_samples WHERE organization_id = :org AND facility_id = :facility
                    AND barcode IN (:barcodes)""", scope(org, facility).addValue("barcodes", barcodes), UUID.class);
    }

    /** False when this specimen of this message has already been kept. */
    public boolean insertRun(UUID id, Equipment e, String hash, int position, String controlId, String kind,
                             String specimenIds, String patientIds, UUID sampleId, boolean ambiguous, Instant at) {
        return jdbc.update("""
                INSERT INTO lab_analyser_runs (id, equipment_id, organization_id, facility_id, message_hash, position,
                    control_id, kind, specimen_ids, patient_ids, sample_id, ambiguous, received_at)
                VALUES (:id, :equipment, :org, :facility, :hash, :position, :control, :kind, :specimens, :patients,
                    :sample, :ambiguous, :at)
                ON CONFLICT (equipment_id, message_hash, position) DO NOTHING""",
                scope(e.organizationId(), e.facilityId()).addValue("id", id).addValue("equipment", e.id())
                        .addValue("hash", hash).addValue("position", position).addValue("control", controlId)
                        .addValue("kind", kind).addValue("specimens", specimenIds).addValue("patients", patientIds)
                        .addValue("sample", sampleId).addValue("ambiguous", ambiguous)
                        .addValue("at", Timestamp.from(at))) == 1;
    }

    public void insertReading(UUID runId, int position, String code, String name, String value, String unit,
                              String flags, String status, boolean isFinal, Instant analysedAt) {
        jdbc.update("""
                INSERT INTO lab_analyser_readings (id, run_id, position, code, name, value, unit, flags, result_status,
                    is_final, analysed_at)
                VALUES (:id, :run, :position, :code, :name, :value, :unit, :flags, :status, :final, :at)""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("run", runId).addValue("position", position)
                        .addValue("code", code).addValue("name", name).addValue("value", value).addValue("unit", unit)
                        .addValue("flags", flags).addValue("status", status).addValue("final", isFinal)
                        .addValue("at", analysedAt == null ? null : Timestamp.from(analysedAt)));
    }

    // Reading back

    /** Everything sent for the specimen now being worked on, newest run first. */
    public List<StoredReading> forOrder(UUID orderId) {
        return jdbc.query("""
                SELECT d.*, r.seq, r.equipment_id, r.patient_ids, r.received_at, e.name AS analyser_name
                FROM lab_analyser_readings d JOIN lab_analyser_runs r ON r.id = d.run_id
                    JOIN lab_samples s ON s.id = r.sample_id JOIN lab_equipment e ON e.id = r.equipment_id
                WHERE s.lab_order_id = :order AND s.status <> 'REJECTED'
                ORDER BY r.seq DESC, d.position""", new MapSqlParameterSource("order", orderId),
                (rs, i) -> new StoredReading(rs.getObject("id", UUID.class), rs.getObject("run_id", UUID.class),
                        rs.getLong("seq"), rs.getObject("equipment_id", UUID.class), rs.getString("analyser_name"),
                        rs.getString("patient_ids"), instant(rs, "received_at"), rs.getString("code"),
                        rs.getString("value"), rs.getString("unit"), rs.getString("flags"), rs.getBoolean("is_final"),
                        instant(rs, "analysed_at")));
    }

    /** What each analyser's codes stand for in one test. */
    public Map<UUID, List<MappedCode>> codesFor(UUID testId) {
        Map<UUID, List<MappedCode>> out = new LinkedHashMap<>();
        jdbc.query("SELECT * FROM lab_analyser_codes WHERE test_id = :test", new MapSqlParameterSource("test", testId),
                rs -> {
                    out.computeIfAbsent(rs.getObject("equipment_id", UUID.class), k -> new ArrayList<>())
                            .add(new MappedCode(rs.getString("code"), testId, rs.getString("analyte_code"),
                                    rs.getString("unit")));
                });
        return out;
    }

    /** Of these orders, the ones whose current specimen an analyser has sent something for. */
    public Set<UUID> ordersWithReadings(Collection<UUID> orderIds) {
        if (orderIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT s.lab_order_id FROM lab_samples s JOIN lab_analyser_runs r ON r.sample_id = s.id
                WHERE s.lab_order_id IN (:ids) AND s.status <> 'REJECTED'""",
                new MapSqlParameterSource("ids", orderIds), UUID.class));
    }

    public List<RunView> runs(UUID org, UUID facility, boolean unmatchedOnly, Instant since, int limit) {
        Map<UUID, RunView> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT r.*, e.name AS analyser_name, s.status AS sample_status
                FROM lab_analyser_runs r JOIN lab_equipment e ON e.id = r.equipment_id
                    LEFT JOIN lab_samples s ON s.id = r.sample_id
                WHERE r.organization_id = :org AND r.facility_id = :facility AND r.received_at >= :since"""
                + (unmatchedOnly ? " AND r.kind = 'PATIENT' AND (s.id IS NULL OR s.status = 'REJECTED')" : "")
                + " ORDER BY r.seq DESC LIMIT " + limit, scope(org, facility).addValue("since", Timestamp.from(since)),
                rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    String kind = rs.getString("kind");
                    String sample = rs.getString("sample_status");
                    String state = !kind.equals("PATIENT") ? kind
                            : rs.getBoolean("ambiguous") ? "SPECIMEN_AMBIGUOUS"
                            : sample == null ? "SPECIMEN_UNKNOWN"
                            : sample.equals("REJECTED") ? "SPECIMEN_REJECTED" : "MATCHED";
                    out.put(id, new RunView(id, rs.getObject("equipment_id", UUID.class), rs.getString("analyser_name"),
                            instant(rs, "received_at"), state, rs.getString("specimen_ids"), new ArrayList<>()));
                });
        if (!out.isEmpty()) {
            jdbc.query("SELECT * FROM lab_analyser_readings WHERE run_id IN (:ids) ORDER BY position",
                    new MapSqlParameterSource("ids", out.keySet()), rs -> {
                        out.get(rs.getObject("run_id", UUID.class)).readings().add(new SentReading(rs.getString("code"),
                                rs.getString("name"), rs.getString("value"), rs.getString("unit"),
                                rs.getString("flags"), rs.getString("result_status")));
                    });
        }
        return new ArrayList<>(out.values());
    }

    private static MapSqlParameterSource params(UUID id, UUID org, UUID facility, AnalyserRequest r, UUID by, Instant at) {
        return scope(org, facility).addValue("id", id).addValue("name", r.name().strip())
                .addValue("protocol", r.protocol()).addValue("address", r.address())
                .addValue("status", r.active() ? "ACTIVE" : "INACTIVE").addValue("sender", r.sender().strip())
                .addValue("at", Timestamp.from(at)).addValue("by", by);
    }

    private static MapSqlParameterSource scope(UUID org, UUID facility) {
        return new MapSqlParameterSource("org", org).addValue("facility", facility);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
