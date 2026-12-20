package health.selam.hms.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class PharmacyFlowIT extends PharmacyIT {

    @Test
    @DisplayName("The formulary: pharmacists list medicines, codes are fixed, stale edits refused, changes published")
    void formulary() {
        JsonNode amox = amoxicillin();
        assertThat(amox.get("code").asText()).isEqualTo("AMOX500");
        assertThat(post("/api/v1/pharmacy/medicines", doctor,
                medicine("PARA", "Paracetamol", "500 mg", "TABLET", "TABLET", null, false)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(code(post("/api/v1/pharmacy/medicines", pharm,
                medicine("AMOX500", "Amoxicillin", "250 mg", "CAPSULE", "CAPSULE", "PENICILLIN", false))))
                .isEqualTo("MEDICINE_TAKEN");

        Map<String, Object> change = medicine("AMOX501", "Amoxicillin", "500 mg", "CAPSULE", "CAPSULE", "PENICILLIN",
                false);
        change.put("version", amox.get("version").asLong());
        String path = "/api/v1/pharmacy/medicines/" + amox.get("id").asText();
        assertThat(code(put(path, pharm, change))).isEqualTo("MEDICINE_CODE_FIXED");
        change.put("code", "AMOX500");
        change.put("brandName", "Amoxil");
        JsonNode saved = data(put(path, pharm, change));
        assertThat(saved.get("brandName").asText()).isEqualTo("Amoxil");
        assertThat(code(put(path, pharm, change))).isEqualTo("MEDICINE_CHANGED");

        // The doctor reads the formulary to prescribe from it.
        assertThat(data(get("/api/v1/pharmacy/medicines?activeOnly=true", doctor))).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'MedicineChanged' "
                + "AND aggregate_id = ?", Integer.class, UUID.fromString(amox.get("id").asText()))).isEqualTo(2);
    }

    @Test
    @DisplayName("Stock: received by batch, expired refused, one expiry per batch, corrections never below zero")
    void stock() {
        String amox = amoxicillin().get("id").asText();
        JsonNode soon = receive(amox, "AM-0301", "2027-03-01", "20");
        assertThat(soon.get("expiringSoon").asBoolean()).isTrue();
        JsonNode later = receive(amox, "AM-1201", "2028-01-01", "100");
        assertThat(later.get("expiringSoon").asBoolean()).isFalse();
        // The same batch again adds to it.
        assertThat(receive(amox, "AM-0301", "2027-03-01", "10").get("available").decimalValue())
                .isEqualByComparingTo("30");

        assertThat(code(post("/api/v1/pharmacy/stock/receipts", store, Map.of("medicineId", amox,
                "batchNumber", "AM-OLD", "expiryDate", "2027-01-04", "quantity", "5")))).isEqualTo("BATCH_EXPIRED");
        assertThat(code(post("/api/v1/pharmacy/stock/receipts", store, Map.of("medicineId", amox,
                "batchNumber", "AM-0301", "expiryDate", "2027-04-01", "quantity", "5"))))
                .isEqualTo("BATCH_EXPIRY_MISMATCH");
        assertThat(post("/api/v1/pharmacy/stock/receipts", doctor, Map.of("medicineId", amox,
                "batchNumber", "X", "expiryDate", "2028-04-01", "quantity", "5")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        String stockId = soon.get("stockId").asText();
        String adjust = "/api/v1/pharmacy/stock/" + stockId + "/adjustments";
        assertThat(code(post(adjust, store, Map.of("change", "-31", "reason", "Count")))).isEqualTo("STOCK_BELOW_ZERO");
        assertThat(code(post(adjust, store, Map.of("change", "-2")))).isEqualTo("VALIDATION_FAILED");
        assertThat(data(post(adjust, store, Map.of("change", "-2", "reason", "Two capsules crushed")))
                .get("available").decimalValue()).isEqualByComparingTo("28");

        // Another branch sees none of it, and cannot correct it.
        assertThat(data(get("/api/v1/pharmacy/stock", piassaPharm))).isEmpty();
        assertThat(code(post(adjust, piassaPharm, Map.of("change", "1", "reason", "x")))).isEqualTo("STOCK_NOT_FOUND");

        assertThat(data(get("/api/v1/pharmacy/stock", pharm))).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements WHERE facility_id = ?", Integer.class,
                bole)).isEqualTo(4);
        // The ledger is added to, never changed.
        assertThatThrownBy(() -> jdbc.update("UPDATE stock_movements SET quantity = 0 WHERE facility_id = ?", bole))
                .hasMessageContaining("ledger");
    }

    @Test
    @DisplayName("Verified, then dispensed from the batch expiring first; stock, item and prescription follow")
    void dispenseFirstExpiringFirst() {
        String amox = amoxicillin().get("id").asText();
        receive(amox, "AM-1201", "2028-01-01", "100");
        receive(amox, "AM-0301", "2027-03-01", "15");
        UUID patient = PATIENTS.patient("ACTIVE", "FEMALE", 34);
        UUID encounter = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        UUID rxId = prescribe(order, encounter, patient, "AMOX500", "21", "ROUTINE");
        // The same event twice files one item.
        assertThat(prescribe(order, encounter, patient, "AMOX500", "21", "ROUTINE")).isEqualTo(rxId);

        JsonNode queue = data(get("/api/v1/pharmacy/prescriptions", pharm));
        assertThat(queue).hasSize(1);
        assertThat(queue.get(0).get("toVerify").asInt()).isEqualTo(1);
        assertThat(data(get("/api/v1/pharmacy/prescriptions", piassaPharm))).isEmpty();
        assertThat(get("/api/v1/pharmacy/prescriptions", store).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        String rx = "/api/v1/pharmacy/prescriptions/" + rxId;
        JsonNode open = data(get(rx, pharm));
        String item = itemId(open, "AMOX500");
        assertThat(open.at("/items/0/onHand").decimalValue()).isEqualByComparingTo("115");
        assertThat(open.at("/items/0/plan/0/batchNumber").asText()).isEqualTo("AM-0301");
        assertThat(code(post(rx + "/dispense", pharm, dispense(item, "21")))).isEqualTo("ITEM_NOT_VERIFIED");
        assertThat(code(get(rx, piassaPharm))).isEqualTo("PRESCRIPTION_NOT_FOUND");

        assertThat(data(post(rx + "/items/" + item + "/verify", pharm, null)).get("status").asText())
                .isEqualTo("IN_PREPARATION");
        assertThat(code(post(rx + "/items/" + item + "/verify", pharm, null))).isEqualTo("ITEM_NOT_PENDING");
        // Verified is charged, not yet paid: nothing is given out until billing says it is settled.
        String charged = jdbc.queryForObject("SELECT payload::text FROM outbox_event WHERE event_type = "
                + "'MedicationVerified' AND aggregate_id = ?", String.class, rxId);
        assertThat(charged).contains("\"prescriptionItemId\": \"" + item + "\"").contains("\"quantity\": \"21\"")
                .contains("\"medicineCode\": \"AMOX500\"");
        assertThat(code(post(rx + "/dispense", pharm, dispense(item, "18")))).isEqualTo("PAYMENT_REQUIRED");
        assertThat(data(get(rx, pharm)).at("/items/0/payment").isNull()).isTrue();
        // The database refuses it too.
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE prescription_items SET dispensed_quantity = 1 WHERE id = ?::uuid", item))
                .hasMessageContaining("chk_item_paid_before_given");
        paid(item);
        assertThat(data(get(rx, pharm)).at("/items/0/payment/invoiceNumber").asText()).isEqualTo("BOLE-INV-2027-000001");
        assertThat(code(post(rx + "/dispense", pharm, dispense(item, "22")))).isEqualTo("QUANTITY_EXCEEDS_PRESCRIBED");

        JsonNode part = data(post(rx + "/dispense", pharm, dispense(item, "18")));
        assertThat(part.get("status").asText()).isEqualTo("PARTIALLY_DISPENSED");
        assertThat(part.at("/items/0/dispensedQuantity").decimalValue()).isEqualByComparingTo("18");
        JsonNode lines = part.at("/dispensings/0/lines");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).get("batchNumber").asText()).isEqualTo("AM-0301");
        assertThat(lines.get(0).get("quantity").decimalValue()).isEqualByComparingTo("15");
        assertThat(lines.get(1).get("batchNumber").asText()).isEqualTo("AM-1201");
        assertThat(lines.get(1).get("quantity").decimalValue()).isEqualByComparingTo("3");
        assertThat(part.at("/dispensings/0/dispensedByName").asText()).isEqualTo("Hirut Tesfaye");

        JsonNode done = data(post(rx + "/dispense", pharm, dispense(item, "3")));
        assertThat(done.get("status").asText()).isEqualTo("DISPENSED");
        assertThat(done.at("/items/0/status").asText()).isEqualTo("DISPENSED");
        assertThat(code(post(rx + "/dispense", pharm, dispense(item, "1")))).isEqualTo("ITEM_NOT_VERIFIED");

        JsonNode levels = data(get("/api/v1/pharmacy/stock", pharm));
        assertThat(levels).hasSize(1);
        assertThat(levels.get(0).get("available").decimalValue()).isEqualByComparingTo("94");
        assertThat(data(get("/api/v1/pharmacy/prescriptions", pharm))).isEmpty();
        assertThat(data(get("/api/v1/pharmacy/prescriptions?open=false", pharm))).hasSize(1);

        // The doctor sees what was given, but not the stock.
        JsonNode seen = data(get("/api/v1/pharmacy/prescriptions/by-encounter/" + encounter, doctor));
        assertThat(seen.get("status").asText()).isEqualTo("DISPENSED");
        assertThat(seen.at("/items/0/onHand").isNull()).isTrue();
        assertThat(seen.get("dispensings")).hasSize(2);
        assertThat(data(get("/api/v1/pharmacy/prescriptions/by-encounter/" + UUID.randomUUID(), doctor)).isNull())
                .isTrue();

        List<Map<String, Object>> events = jdbc.queryForList("SELECT payload::text AS p FROM outbox_event "
                + "WHERE event_type = 'MedicationDispensed' AND aggregate_id = ?", rxId);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).get("p").toString()).contains("\"medicineCode\": \"AMOX500\"")
                .contains("\"quantity\": \"18\"").contains("\"medicineName\": \"Amoxicillin 500 mg capsule\"")
                .doesNotContain("price");
    }

    @Test
    @DisplayName("A controlled medicine is dispensed by a second pharmacist, and the register names both")
    void controlledNeedsSecondPharmacist() {
        String morph = morphine().get("id").asText();
        receive(morph, "MS-01", "2028-01-01", "10");
        UUID patient = PATIENTS.patient("ACTIVE", "MALE", 61);
        UUID rxId = prescribe(UUID.randomUUID(), patient, "MORPH10", "6", "URGENT");
        String rx = "/api/v1/pharmacy/prescriptions/" + rxId;
        String item = itemId(data(get(rx, pharm)), "MORPH10");
        data(post(rx + "/items/" + item + "/verify", pharm, null));
        paid(item);

        assertThat(code(post(rx + "/dispense", pharm, dispense(item, "6")))).isEqualTo("SECOND_PHARMACIST_REQUIRED");
        JsonNode done = data(post(rx + "/dispense", pharm2, dispense(item, "6")));
        assertThat(done.at("/dispensings/0/checkedByName").asText()).isEqualTo("Hirut Tesfaye");
        assertThat(done.at("/dispensings/0/dispensedByName").asText()).isEqualTo("Meron Assefa");

        List<Map<String, Object>> register = jdbc.queryForList("SELECT movement_type, balance_before, change, "
                + "balance_after, recorded_by, witnessed_by FROM controlled_register WHERE facility_id = ? "
                + "ORDER BY recorded_at, movement_type DESC", bole);
        assertThat(register).hasSize(2);
        assertThat(register.get(0).get("movement_type")).isEqualTo("RECEIPT");
        assertThat(register.get(1).get("movement_type")).isEqualTo("DISPENSE");
        assertThat(new java.math.BigDecimal(register.get(1).get("balance_before").toString()))
                .isEqualByComparingTo("10");
        assertThat(new java.math.BigDecimal(register.get(1).get("balance_after").toString())).isEqualByComparingTo("4");
        assertThat(register.get(1).get("recorded_by")).isEqualTo(pharm2Id);
        assertThat(register.get(1).get("witnessed_by")).isEqualTo(pharmId);
    }

    @Test
    @DisplayName("Short stock is refused; expired and recalled batches are never used")
    void unusableStock() {
        String amox = amoxicillin().get("id").asText();
        JsonNode recalled = receive(amox, "AM-RC", "2028-06-01", "50");
        receive(amox, "AM-OK", "2027-02-01", "5");
        assertThat(code(post("/api/v1/pharmacy/batches/" + recalled.get("batchId").asText() + "/recall", store,
                Map.of())))
                .isEqualTo("VALIDATION_FAILED");
        data(post("/api/v1/pharmacy/batches/" + recalled.get("batchId").asText() + "/recall", store,
                Map.of("reason", "Manufacturer recall notice 2027-014")));
        assertThat(code(post("/api/v1/pharmacy/stock/receipts", store, Map.of("medicineId", amox,
                "batchNumber", "AM-RC", "expiryDate", "2028-06-01", "quantity", "5")))).isEqualTo("BATCH_NOT_ACTIVE");

        UUID patient = PATIENTS.patient("ACTIVE", "FEMALE", 34);
        UUID rxId = prescribe(UUID.randomUUID(), patient, "AMOX500", "10", "ROUTINE");
        String rx = "/api/v1/pharmacy/prescriptions/" + rxId;
        String item = itemId(data(get(rx, pharm)), "AMOX500");
        JsonNode verified = data(post(rx + "/items/" + item + "/verify", pharm, null));
        assertThat(verified.at("/items/0/onHand").decimalValue()).isEqualByComparingTo("5");
        paid(item);
        assertThat(code(post(rx + "/dispense", pharm, dispense(item, "10")))).isEqualTo("INSUFFICIENT_STOCK");

        // A month on, the remaining batch has expired.
        CLOCK.set(NOW.plus(java.time.Duration.ofDays(28)));
        assertThat(code(post(rx + "/dispense", pharm, dispense(item, "5")))).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dispensing_records WHERE prescription_id = ?",
                Integer.class, rxId)).isZero();
    }

    @Test
    @DisplayName("Rejection: unknown medicines are filed rejected; a pharmacist rejects with a reason")
    void rejection() {
        amoxicillin();
        UUID patient = PATIENTS.patient("ACTIVE", "FEMALE", 34);
        UUID encounter = UUID.randomUUID();
        UUID rxId = prescribe(encounter, patient, "NOT-LISTED", "5", "ROUTINE");
        prescribe(encounter, patient, "AMOX500", "21", "ROUTINE");
        String rx = "/api/v1/pharmacy/prescriptions/" + rxId;
        JsonNode open = data(get(rx, pharm));
        assertThat(open.get("items")).hasSize(2);
        assertThat(open.at("/items/0/status").asText()).isEqualTo("REJECTED");
        assertThat(open.at("/items/0/rejectedReason").asText()).contains("NOT-LISTED");

        String item = itemId(open, "AMOX500");
        assertThat(code(post(rx + "/items/" + item + "/reject", pharm, Map.of()))).isEqualTo("VALIDATION_FAILED");
        JsonNode cancelled = data(post(rx + "/items/" + item + "/reject", pharm,
                Map.of("reason", "Patient already on co-amoxiclav from the ward")));
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(code(post(rx + "/items/" + item + "/reject", pharm, Map.of("reason", "again"))))
                .isEqualTo("ITEM_NOT_REJECTABLE");
        // Rejected before verification: it was never charged, so billing is told nothing.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'PrescriptionItemRejected' "
                + "AND aggregate_id = ?", Integer.class, rxId)).isZero();
    }

    @Test
    @DisplayName("A verified medicine rejected before payment is withdrawn from billing; a paid one is not rejected")
    void rejectionAfterCharging() {
        amoxicillin();
        UUID patient = PATIENTS.patient("ACTIVE", "FEMALE", 34);
        UUID first = prescribe(UUID.randomUUID(), patient, "AMOX500", "21", "ROUTINE");
        String rx = "/api/v1/pharmacy/prescriptions/" + first;
        String item = itemId(data(get(rx, pharm)), "AMOX500");
        data(post(rx + "/items/" + item + "/verify", pharm, null));
        data(post(rx + "/items/" + item + "/reject", pharm, Map.of("reason", "Allergy found on review")));
        assertThat(jdbc.queryForObject("SELECT payload::text FROM outbox_event WHERE event_type = "
                + "'PrescriptionItemRejected' AND aggregate_id = ?", String.class, first)).contains(item);

        UUID second = prescribe(UUID.randomUUID(), patient, "AMOX500", "10", "ROUTINE");
        String rx2 = "/api/v1/pharmacy/prescriptions/" + second;
        String paidItem = itemId(data(get(rx2, pharm)), "AMOX500");
        data(post(rx2 + "/items/" + paidItem + "/verify", pharm, null));
        paid(paidItem);
        assertThat(code(post(rx2 + "/items/" + paidItem + "/reject", pharm, Map.of("reason", "Changed my mind"))))
                .isEqualTo("ITEM_PAID");
    }

    @Test
    @DisplayName("A deferral releases the item; the payment after it replaces the deferral; other organisations' are ignored")
    void deferralThenPayment() {
        String amox = amoxicillin().get("id").asText();
        receive(amox, "AM-1201", "2028-01-01", "100");
        UUID patient = PATIENTS.patient("ACTIVE", "MALE", 70);
        UUID rxId = prescribe(UUID.randomUUID(), patient, "AMOX500", "10", "STAT");
        String rx = "/api/v1/pharmacy/prescriptions/" + rxId;
        String item = itemId(data(get(rx, pharm)), "AMOX500");
        data(post(rx + "/items/" + item + "/verify", pharm, null));

        // Another organisation's clearance naming this item changes nothing.
        dispensing.paymentCleared(UUID.randomUUID(), List.of(UUID.fromString(item)), "PAID", "X-INV-1", "Someone",
                Instant.parse("2027-01-04T06:00:00Z"), null);
        assertThat(code(post(rx + "/dispense", pharm, dispense(item, "10")))).isEqualTo("PAYMENT_REQUIRED");

        dispensing.paymentCleared(org, List.of(UUID.fromString(item)), "DEFERRED", null, "Yonas Haile",
                Instant.parse("2027-01-04T06:00:00Z"), "Emergency admission, family paying tomorrow");
        JsonNode deferred = data(get(rx, pharm)).at("/items/0/payment");
        assertThat(deferred.get("basis").asText()).isEqualTo("DEFERRED");
        assertThat(deferred.get("note").asText()).contains("Emergency admission");
        assertThat(data(post(rx + "/dispense", pharm, dispense(item, "10"))).get("status").asText())
                .isEqualTo("DISPENSED");

        paid(item);
        assertThat(data(get(rx, pharm)).at("/items/0/payment/basis").asText()).isEqualTo("PAID");
    }

    @Test
    @DisplayName("Patients: another branch's patient is refused, and nothing is dispensed for a deceased patient")
    void patientChecks() {
        String amox = amoxicillin().get("id").asText();
        receive(amox, "AM-1201", "2028-01-01", "100");
        UUID elsewhere = PATIENTS.atAnotherBranch();
        UUID rxOther = prescribe(UUID.randomUUID(), elsewhere, "AMOX500", "5", "ROUTINE");
        assertThat(get("/api/v1/pharmacy/prescriptions/" + rxOther, pharm).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        UUID deceased = PATIENTS.patient("DECEASED", "MALE", 80);
        UUID rxId = prescribe(UUID.randomUUID(), deceased, "AMOX500", "5", "ROUTINE");
        String rx = "/api/v1/pharmacy/prescriptions/" + rxId;
        String item = itemId(data(get(rx, pharm)), "AMOX500");
        assertThat(code(post(rx + "/items/" + item + "/verify", pharm, null))).isEqualTo("PATIENT_DECEASED");
    }

    @Test
    @DisplayName("Two lines of one dispensing: each item once, and validated before anything is written")
    void requestShape() {
        String amox = amoxicillin().get("id").asText();
        receive(amox, "AM-1201", "2028-01-01", "100");
        UUID patient = PATIENTS.patient("ACTIVE", "FEMALE", 34);
        UUID rxId = prescribe(UUID.randomUUID(), patient, "AMOX500", "5", "ROUTINE");
        String rx = "/api/v1/pharmacy/prescriptions/" + rxId;
        String item = itemId(data(get(rx, pharm)), "AMOX500");
        data(post(rx + "/items/" + item + "/verify", pharm, null));
        paid(item);
        Map<String, Object> twice = new LinkedHashMap<>();
        twice.put("lines", List.of(Map.of("itemId", item, "quantity", "2"), Map.of("itemId", item, "quantity", "2")));
        twice.put("counselled", true);
        assertThat(code(post(rx + "/dispense", pharm, twice))).isEqualTo("DUPLICATE_LINE");
        assertThat(code(post(rx + "/dispense", pharm, Map.of("lines", List.of(), "counselled", true))))
                .isEqualTo("VALIDATION_FAILED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dispensing_records WHERE prescription_id = ?",
                Integer.class, rxId)).isZero();
    }
}
