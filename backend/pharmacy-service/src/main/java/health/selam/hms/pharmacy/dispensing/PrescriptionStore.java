package health.selam.hms.pharmacy.dispensing;

import health.selam.hms.pharmacy.dispensing.DispensingDtos.DispensedLine;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.DispensingView;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.IncomingPrescription;
import health.selam.hms.pharmacy.dispensing.DispensingDtos.QueueEntry;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PrescriptionStore {

    public record Prescription(UUID id, UUID organizationId, UUID facilityId, UUID patientId, UUID encounterId,
                               UUID prescriberId, String prescriberName, String status, Instant prescribedAt) {}

    public record Item(UUID id, UUID prescriptionId, UUID clinicalOrderId, UUID medicineId, String medicineCode,
                       String medicineName, String dose, String route, String frequency, Integer durationDays,
                       BigDecimal quantity, BigDecimal dispensedQuantity, String unitOfIssue, boolean controlled,
                       String priority, String instructions, String safetyOverrideReason, String status,
                       UUID verifiedBy, String verifiedByName, Instant verifiedAt, String rejectedReason,
                       DispensingDtos.Payment payment) {

        public BigDecimal remaining() {
            return quantity.subtract(dispensedQuantity);
        }

        /** Paid for, or released before payment: it may be given out. */
        public boolean cleared() {
            return payment != null;
        }
    }

    /** What an incoming item is filed as: the formulary listing it matched, or why it was rejected. */
    public record Filing(UUID medicineId, String medicineName, String unitOfIssue, boolean controlled, String status,
                         String rejectedReason) {}

    private final NamedParameterJdbcTemplate jdbc;

    public PrescriptionStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The consultation's prescription, made when its first medication order arrives. */
    public UUID ensurePrescription(IncomingPrescription in) {
        jdbc.update("""
                INSERT INTO prescriptions (id, organization_id, facility_id, patient_id, encounter_id, prescriber_id,
                    prescriber_name, status, prescribed_at)
                VALUES (:id, :org, :f, :patient, :encounter, :by, :byName, 'NEW', :at)
                ON CONFLICT (encounter_id) DO NOTHING""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("org", in.organizationId())
                        .addValue("f", in.facilityId()).addValue("patient", in.patientId())
                        .addValue("encounter", in.encounterId()).addValue("by", in.prescriberId())
                        .addValue("byName", in.prescriberName()).addValue("at", Timestamp.from(in.prescribedAt())));
        return jdbc.queryForObject("SELECT id FROM prescriptions WHERE encounter_id = :e",
                new MapSqlParameterSource("e", in.encounterId()), UUID.class);
    }

    /** False when the order was already filed: events can arrive twice. */
    public boolean insertItem(UUID prescriptionId, IncomingPrescription in, Filing filing) {
        return jdbc.update("""
                INSERT INTO prescription_items (id, prescription_id, clinical_order_id, medicine_id, medicine_code,
                    medicine_name, dose, route, frequency, duration_days, quantity, instructions, unit_of_issue,
                    controlled, priority, safety_override_reason, prescribed_at, status, rejected_reason, position)
                VALUES (:id, :p, :order, :m, :code, :name, :dose, :route, :freq, :days, :q, :instructions, :unit,
                    :controlled, :priority, :override, :at, :status, :rejected,
                    (SELECT COUNT(*) FROM prescription_items WHERE prescription_id = :p))
                ON CONFLICT (clinical_order_id) WHERE clinical_order_id IS NOT NULL DO NOTHING""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("p", prescriptionId)
                        .addValue("order", in.clinicalOrderId()).addValue("m", filing.medicineId())
                        .addValue("code", in.medicineCode()).addValue("name", filing.medicineName())
                        .addValue("dose", in.dose()).addValue("route", in.route()).addValue("freq", in.frequency())
                        .addValue("days", in.durationDays()).addValue("q", in.quantity())
                        .addValue("instructions", in.instructions()).addValue("unit", filing.unitOfIssue())
                        .addValue("controlled", filing.controlled()).addValue("priority", in.priority())
                        .addValue("override", in.safetyOverrideReason())
                        .addValue("at", Timestamp.from(in.prescribedAt())).addValue("status", filing.status())
                        .addValue("rejected", filing.rejectedReason())) == 1;
    }

    public Optional<Prescription> find(UUID org, UUID facility, UUID id) {
        return one("organization_id = :org AND facility_id = :f AND id = :id", "",
                new MapSqlParameterSource("org", org).addValue("f", facility).addValue("id", id));
    }

    public Optional<Prescription> lock(UUID org, UUID facility, UUID id) {
        return one("organization_id = :org AND facility_id = :f AND id = :id", " FOR UPDATE",
                new MapSqlParameterSource("org", org).addValue("f", facility).addValue("id", id));
    }

    public Optional<Prescription> lockById(UUID id) {
        return one("id = :id", " FOR UPDATE", new MapSqlParameterSource("id", id));
    }

    public Optional<Prescription> byEncounter(UUID org, UUID encounterId) {
        return one("organization_id = :org AND encounter_id = :e", "",
                new MapSqlParameterSource("org", org).addValue("e", encounterId));
    }

    public List<Item> items(UUID prescriptionId) {
        return jdbc.query("SELECT * FROM prescription_items WHERE prescription_id = :p ORDER BY position, id",
                new MapSqlParameterSource("p", prescriptionId), (rs, i) -> item(rs));
    }

    public void verify(UUID itemId, UUID by, String byName, Instant at) {
        jdbc.update("""
                UPDATE prescription_items SET status = 'VERIFIED', verified_by = :by, verified_by_name = :name,
                    verified_at = :at WHERE id = :id""",
                new MapSqlParameterSource("id", itemId).addValue("by", by).addValue("name", byName)
                        .addValue("at", Timestamp.from(at)));
    }

    /**
     * Records billing's word that an item's charge is settled. Applies once, except that a deferral is
     * replaced by the payment that follows it. Only an item of that organisation.
     */
    public boolean clearPayment(UUID itemId, UUID organizationId, String basis, String invoiceNumber, String byName,
                                Instant at, String note) {
        return jdbc.update("""
                UPDATE prescription_items i SET payment_basis = :basis, payment_invoice_number = :invoice,
                    payment_cleared_by_name = :by, payment_cleared_at = :at, payment_note = :note
                FROM prescriptions p
                WHERE i.id = :id AND p.id = i.prescription_id AND p.organization_id = :org
                  AND (i.payment_basis IS NULL OR (i.payment_basis = 'DEFERRED' AND :basis = 'PAID'))""",
                new MapSqlParameterSource("id", itemId).addValue("org", organizationId).addValue("basis", basis)
                        .addValue("invoice", invoiceNumber).addValue("by", byName)
                        .addValue("at", Timestamp.from(at)).addValue("note", note)) > 0;
    }

    public void reject(UUID itemId, String reason) {
        jdbc.update("UPDATE prescription_items SET status = 'REJECTED', rejected_reason = :r WHERE id = :id",
                new MapSqlParameterSource("id", itemId).addValue("r", reason));
    }

    public void addDispensed(UUID itemId, BigDecimal quantity) {
        jdbc.update("""
                UPDATE prescription_items SET dispensed_quantity = dispensed_quantity + :q,
                    status = CASE WHEN dispensed_quantity + :q = quantity THEN 'DISPENSED' ELSE 'PARTIALLY_DISPENSED' END
                WHERE id = :id""", new MapSqlParameterSource("id", itemId).addValue("q", quantity));
    }

    public void setStatus(UUID prescriptionId, String status) {
        jdbc.update("UPDATE prescriptions SET status = :s WHERE id = :id",
                new MapSqlParameterSource("id", prescriptionId).addValue("s", status));
    }

    public void insertDispensing(UUID id, UUID prescriptionId, UUID org, UUID facility, UUID by, String byName,
                                 UUID checkedBy, String checkedByName, boolean counselled, Instant at) {
        jdbc.update("""
                INSERT INTO dispensing_records (id, prescription_id, organization_id, facility_id, dispensed_by,
                    dispensed_by_name, checked_by, checked_by_name, counselled, dispensed_at)
                VALUES (:id, :p, :org, :f, :by, :byName, :checked, :checkedName, :counselled, :at)""",
                new MapSqlParameterSource("id", id).addValue("p", prescriptionId).addValue("org", org)
                        .addValue("f", facility).addValue("by", by).addValue("byName", byName)
                        .addValue("checked", checkedBy).addValue("checkedName", checkedByName)
                        .addValue("counselled", counselled).addValue("at", Timestamp.from(at)));
    }

    public void insertDispensedLine(UUID recordId, UUID itemId, UUID batchId, BigDecimal quantity) {
        jdbc.update("""
                INSERT INTO dispensing_items (id, dispensing_record_id, prescription_item_id, medicine_batch_id, quantity)
                VALUES (:id, :r, :item, :batch, :q)""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("r", recordId).addValue("item", itemId)
                        .addValue("batch", batchId).addValue("q", quantity));
    }

    public List<DispensingView> dispensings(UUID prescriptionId) {
        Map<UUID, DispensingView> views = new LinkedHashMap<>();
        jdbc.query("""
                SELECT r.id, r.dispensed_by_name, r.checked_by_name, r.counselled, r.dispensed_at,
                    di.prescription_item_id, pi.medicine_name, b.batch_number, b.expiry_date, di.quantity
                FROM dispensing_records r
                JOIN dispensing_items di ON di.dispensing_record_id = r.id
                JOIN prescription_items pi ON pi.id = di.prescription_item_id
                JOIN medicine_batches b ON b.id = di.medicine_batch_id
                WHERE r.prescription_id = :p ORDER BY r.dispensed_at, r.id, pi.position, b.expiry_date""",
                new MapSqlParameterSource("p", prescriptionId), rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    views.computeIfAbsent(id, k -> {
                        try {
                            return new DispensingView(k, rs.getString("dispensed_by_name"),
                                    rs.getString("checked_by_name"), rs.getBoolean("counselled"),
                                    rs.getTimestamp("dispensed_at").toInstant(), new ArrayList<>());
                        } catch (SQLException e) {
                            throw new IllegalStateException(e);
                        }
                    }).lines().add(new DispensedLine(rs.getObject("prescription_item_id", UUID.class),
                            rs.getString("medicine_name"), rs.getString("batch_number"),
                            rs.getObject("expiry_date", LocalDate.class), rs.getBigDecimal("quantity")));
                });
        return List.copyOf(views.values());
    }

    /** Waiting prescriptions, most urgent first, then oldest; or the latest finished ones. */
    public List<QueueEntry> queue(UUID org, UUID facility, boolean open) {
        String statuses = open ? "('NEW', 'IN_PREPARATION', 'PARTIALLY_DISPENSED')" : "('DISPENSED', 'CANCELLED')";
        String order = open
                ? "urgency DESC, p.prescribed_at ASC"
                : "p.prescribed_at DESC";
        return jdbc.query("""
                SELECT p.id, p.encounter_id, p.patient_id, p.prescriber_name, p.status, p.prescribed_at,
                    COUNT(*) AS items,
                    COUNT(*) FILTER (WHERE i.status = 'PENDING') AS to_verify,
                    COUNT(*) FILTER (WHERE i.status IN ('VERIFIED', 'PARTIALLY_DISPENSED')) AS to_dispense,
                    BOOL_OR(i.controlled AND i.status <> 'REJECTED') AS controlled,
                    MAX(CASE i.priority WHEN 'STAT' THEN 3 WHEN 'URGENT' THEN 2 ELSE 1 END)
                        FILTER (WHERE i.status NOT IN ('REJECTED', 'DISPENSED')) AS urgency
                FROM prescriptions p JOIN prescription_items i ON i.prescription_id = p.id
                WHERE p.organization_id = :org AND p.facility_id = :f AND p.status IN """ + statuses + """

                GROUP BY p.id ORDER BY """ + " " + order + " LIMIT 200",
                new MapSqlParameterSource("org", org).addValue("f", facility),
                (rs, i) -> new QueueEntry(rs.getObject("id", UUID.class), rs.getObject("encounter_id", UUID.class),
                        rs.getObject("patient_id", UUID.class), rs.getString("prescriber_name"),
                        rs.getString("status"), rs.getTimestamp("prescribed_at").toInstant(),
                        switch (rs.getInt("urgency")) {
                            case 3 -> "STAT";
                            case 2 -> "URGENT";
                            default -> "ROUTINE";
                        },
                        rs.getInt("items"), rs.getInt("to_verify"), rs.getInt("to_dispense"),
                        rs.getBoolean("controlled")));
    }

    private Optional<Prescription> one(String where, String suffix, MapSqlParameterSource params) {
        return jdbc.query("SELECT * FROM prescriptions WHERE " + where + suffix, params,
                (rs, i) -> new Prescription(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                        rs.getObject("facility_id", UUID.class), rs.getObject("patient_id", UUID.class),
                        rs.getObject("encounter_id", UUID.class), rs.getObject("prescriber_id", UUID.class),
                        rs.getString("prescriber_name"), rs.getString("status"),
                        rs.getTimestamp("prescribed_at").toInstant())).stream().findFirst();
    }

    private static Item item(ResultSet rs) throws SQLException {
        Timestamp verifiedAt = rs.getTimestamp("verified_at");
        return new Item(rs.getObject("id", UUID.class), rs.getObject("prescription_id", UUID.class),
                rs.getObject("clinical_order_id", UUID.class), rs.getObject("medicine_id", UUID.class),
                rs.getString("medicine_code"), rs.getString("medicine_name"), rs.getString("dose"),
                rs.getString("route"), rs.getString("frequency"), (Integer) rs.getObject("duration_days"),
                rs.getBigDecimal("quantity"), rs.getBigDecimal("dispensed_quantity"), rs.getString("unit_of_issue"),
                rs.getBoolean("controlled"), rs.getString("priority"), rs.getString("instructions"),
                rs.getString("safety_override_reason"), rs.getString("status"),
                rs.getObject("verified_by", UUID.class), rs.getString("verified_by_name"),
                verifiedAt == null ? null : verifiedAt.toInstant(), rs.getString("rejected_reason"), payment(rs));
    }

    private static DispensingDtos.Payment payment(ResultSet rs) throws SQLException {
        String basis = rs.getString("payment_basis");
        if (basis == null) {
            return null;
        }
        return new DispensingDtos.Payment(basis, rs.getString("payment_invoice_number"),
                rs.getString("payment_cleared_by_name"), rs.getTimestamp("payment_cleared_at").toInstant(),
                rs.getString("payment_note"));
    }
}
