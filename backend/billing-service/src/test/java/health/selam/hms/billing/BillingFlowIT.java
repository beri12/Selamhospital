package health.selam.hms.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class BillingFlowIT extends BillingIT {

    @Test
    @DisplayName("Lab and pharmacy charges are priced, issued, part paid in cash with change, then paid by transfer")
    void chargeIssuePay() {
        price("CBC", "Complete blood count", "150.00");
        price("AMOX500", "Amoxicillin 500 mg capsule", "12.50");
        UUID patient = PATIENTS.patient("ACTIVE", "F", 34);
        UUID encounter = UUID.randomUUID();
        labOrdered(UUID.randomUUID(), encounter, patient, "CBC", "Complete blood count");
        UUID item = UUID.randomUUID();
        verified(item, encounter, patient, "AMOX500", "Amoxicillin 500 mg", "21");
        String id = invoiceOf(encounter);

        JsonNode open = data(get("/api/v1/billing/invoices/" + id, cashier));
        assertThat(open.get("status").asText()).isEqualTo("OPEN");
        assertThat(open.get("invoiceNumber").isNull()).isTrue();
        assertThat(open.get("lines")).hasSize(2);
        assertThat(open.get("lines").get(1).get("lineTotal").decimalValue()).isEqualByComparingTo("262.50");
        assertThat(open.get("total").decimalValue()).isEqualByComparingTo("412.50");
        assertThat(open.get("currency").asText()).isEqualTo("ETB");

        JsonNode issued = data(post("/api/v1/billing/invoices/" + id + "/issue", clerk, null));
        assertThat(issued.get("status").asText()).isEqualTo("ISSUED");
        assertThat(issued.get("invoiceNumber").asText()).isEqualTo("BOLE-INV-2027-000001");
        assertThat(issued.get("issuedByName").asText()).isEqualTo("Selam Girma");

        openShift(cashier, "200.00");
        JsonNode first = data(post("/api/v1/billing/invoices/" + id + "/payments", cashier,
                cash("300.00", "500.00", key())));
        assertThat(first.get("receiptNumber").asText()).isEqualTo("BOLE-RCT-2027-000001");
        assertThat(first.get("changeGiven").decimalValue()).isEqualByComparingTo("200.00");
        assertThat(first.get("outstandingAfter").decimalValue()).isEqualByComparingTo("112.50");
        assertThat(first.get("facilityName").asText()).isEqualTo("Selam Bole");
        assertThat(first.get("takenByName").asText()).isEqualTo("Tigist Alemu");
        assertThat(first.get("lines")).hasSize(2);
        assertThat(data(get("/api/v1/billing/invoices/" + id, cashier)).get("status").asText()).isEqualTo("PART_PAID");

        ResponseEntity<String> over = post("/api/v1/billing/invoices/" + id + "/payments", cashier,
                Map.of("method", "BANK_TRANSFER", "amount", "200.00", "reference", "CBE-1", "idempotencyKey", key()));
        assertThat(over.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(code(over)).isEqualTo("OVERPAYMENT");

        JsonNode second = data(post("/api/v1/billing/invoices/" + id + "/payments", cashier,
                Map.of("method", "BANK_TRANSFER", "amount", "112.50", "reference", "CBE-778812", "idempotencyKey",
                        key())));
        assertThat(second.get("receiptNumber").asText()).isEqualTo("BOLE-RCT-2027-000002");
        assertThat(second.get("outstandingAfter").decimalValue()).isEqualByComparingTo("0");
        JsonNode paid = data(get("/api/v1/billing/invoices/" + id, cashier));
        assertThat(paid.get("status").asText()).isEqualTo("PAID");
        assertThat(paid.get("payments")).hasSize(2);
        // The first receipt, read again later, still shows what was owed after it.
        String firstId = first.get("paymentId").asText();
        assertThat(data(get("/api/v1/billing/payments/" + firstId + "/receipt", clerk)).get("outstandingAfter")
                .decimalValue()).isEqualByComparingTo("112.50");

        ResponseEntity<String> again = post("/api/v1/billing/invoices/" + id + "/payments", cashier,
                cash("1.00", "1.00", key()));
        assertThat(code(again)).isEqualTo("INVOICE_PAID");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE aggregate_id = ?::uuid AND event_type "
                + "IN ('InvoiceIssued', 'PaymentReceived')", Integer.class, id)).isEqualTo(3);
        String payload = jdbc.queryForObject("SELECT payload::text FROM outbox_event WHERE aggregate_id = ?::uuid AND "
                + "event_type = 'InvoiceIssued'", String.class, id);
        assertThat(payload).contains("\"total\": \"412.50\"").doesNotContain("Amoxicillin").doesNotContain("CBC");

        // Paid in full, and only then: the pharmacy is told the medicine's charge is settled.
        String cleared = jdbc.queryForObject("SELECT payload::text FROM outbox_event WHERE aggregate_id = ?::uuid AND "
                + "event_type = 'ChargesCleared'", String.class, id);
        assertThat(cleared).contains("\"basis\": \"PAID\"").contains(item.toString())
                .contains("PRESCRIPTION_ITEM").contains("BOLE-INV-2027-000001");
    }

    @Test
    @DisplayName("Payment is deferred only by billing.approve, with a reason, for an invoice holding medicines")
    void deferral() {
        price("AMOX500", "Amoxicillin 500 mg capsule", "12.50");
        price("CBC", "Complete blood count", "150.00");
        UUID patient = PATIENTS.patient("ACTIVE", "M", 61);
        UUID encounter = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        verified(item, encounter, patient, "AMOX500", "Amoxicillin 500 mg", "10");
        String id = invoiceOf(encounter);

        ResponseEntity<String> byCashier = post("/api/v1/billing/invoices/" + id + "/defer", cashier,
                Map.of("reason", "Emergency admission, family paying tomorrow"));
        assertThat(byCashier.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ResponseEntity<String> noReason = post("/api/v1/billing/invoices/" + id + "/defer", supervisor,
                Map.of("reason", "  "));
        assertThat(noReason.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE aggregate_id = ?::uuid AND "
                + "event_type = 'ChargesCleared'", Integer.class, id)).isZero();

        JsonNode deferred = data(post("/api/v1/billing/invoices/" + id + "/defer", supervisor,
                Map.of("reason", "Emergency admission, family paying tomorrow")));
        // What is owed does not change.
        assertThat(deferred.get("status").asText()).isEqualTo("OPEN");
        assertThat(deferred.get("total").decimalValue()).isEqualByComparingTo("125.00");
        assertThat(deferred.get("deferrals")).hasSize(1);
        assertThat(deferred.get("deferrals").get(0).get("deferredByName").asText()).isEqualTo("Yonas Haile");
        assertThat(deferred.get("deferrals").get(0).get("charges").asInt()).isEqualTo(1);
        String cleared = jdbc.queryForObject("SELECT payload::text FROM outbox_event WHERE aggregate_id = ?::uuid AND "
                + "event_type = 'ChargesCleared'", String.class, id);
        assertThat(cleared).contains("\"basis\": \"DEFERRED\"").contains(item.toString())
                .contains("Emergency admission");

        // A deferral is kept as made.
        assertThatThrownBy(() -> jdbc.update("DELETE FROM payment_deferrals WHERE invoice_id = ?::uuid", id))
                .hasMessageContaining("kept as written");

        // An invoice with no medicines has nothing to release.
        UUID other = UUID.randomUUID();
        labOrdered(UUID.randomUUID(), other, patient, "CBC", "Complete blood count");
        ResponseEntity<String> nothing = post("/api/v1/billing/invoices/" + invoiceOf(other) + "/defer", supervisor,
                Map.of("reason", "Emergency admission"));
        assertThat(code(nothing)).isEqualTo("NOTHING_TO_RELEASE");
    }

    @Test
    @DisplayName("A charge with no approved price waits; the invoice is issued once the price is approved")
    void unpricedWaits() {
        UUID patient = PATIENTS.patient("ACTIVE", "M", 50);
        UUID encounter = UUID.randomUUID();
        labOrdered(UUID.randomUUID(), encounter, patient, "LIPID", "Lipid profile");
        String id = invoiceOf(encounter);
        JsonNode open = data(get("/api/v1/billing/invoices/" + id, cashier));
        assertThat(open.get("unpricedLines").asInt()).isEqualTo(1);
        assertThat(open.get("lines").get(0).get("unitPrice").isNull()).isTrue();
        assertThat(open.get("total").decimalValue()).isEqualByComparingTo("0");

        ResponseEntity<String> refused = post("/api/v1/billing/invoices/" + id + "/issue", cashier, null);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(code(refused)).isEqualTo("CHARGES_UNPRICED");
        assertThat(read(refused).path("error").path("message").asText()).contains("Lipid profile (LIPID)");

        // A price that starts after the day of the test does not apply to it.
        price("LIPID", "Lipid profile", null, "400.00", LocalDate.of(2027, 1, 5), null);
        assertThat(code(post("/api/v1/billing/invoices/" + id + "/issue", cashier, null))).isEqualTo("CHARGES_UNPRICED");
        price("LIPID", "Lipid profile", null, "380.00", LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 4));
        JsonNode issued = data(post("/api/v1/billing/invoices/" + id + "/issue", cashier, null));
        assertThat(issued.get("total").decimalValue()).isEqualByComparingTo("380.00");
        assertThat(issued.get("lines").get(0).get("status").asText()).isEqualTo("PRICED");
    }

    @Test
    @DisplayName("A source is billed once; an issued invoice's lines are frozen, and later charges open a new invoice")
    void billedOnceAndFrozen() {
        price("CBC", "Complete blood count", "150.00");
        UUID patient = PATIENTS.patient("ACTIVE", "F", 20);
        UUID encounter = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        labOrdered(order, encounter, patient, "CBC", "Complete blood count");
        labOrdered(order, encounter, patient, "CBC", "Complete blood count");
        String id = invoiceOf(encounter);
        assertThat(data(get("/api/v1/billing/invoices/" + id, cashier)).get("lines")).hasSize(1);
        data(post("/api/v1/billing/invoices/" + id + "/issue", cashier, null));

        assertThatThrownBy(() -> jdbc.update("UPDATE invoice_lines SET quantity = 2 WHERE invoice_id = ?::uuid", id))
                .hasMessageContaining("only while the invoice is open");
        ResponseEntity<String> late = post("/api/v1/billing/invoices/" + id + "/charges", cashier,
                Map.of("serviceCode", "CBC", "quantity", "1"));
        assertThat(code(late)).isEqualTo("INVOICE_NOT_OPEN");

        labOrdered(UUID.randomUUID(), encounter, patient, "CBC", "Complete blood count");
        String supplementary = invoiceOf(encounter);
        assertThat(supplementary).isNotEqualTo(id);
        JsonNode list = data(get("/api/v1/billing/invoices?patientId=" + patient, cashier));
        assertThat(list).hasSize(2);
        assertThat(data(get("/api/v1/billing/invoices?status=UNPAID", cashier)).toString()).contains(id)
                .doesNotContain(supplementary);
    }

    @Test
    @DisplayName("Payments need an open shift, an issued invoice, the cash handed over, and a transfer reference")
    void paymentRules() {
        price("CBC", "Complete blood count", "150.00");
        UUID patient = PATIENTS.patient("ACTIVE", "F", 40);
        UUID encounter = UUID.randomUUID();
        labOrdered(UUID.randomUUID(), encounter, patient, "CBC", "Complete blood count");
        String id = invoiceOf(encounter);
        String pay = "/api/v1/billing/invoices/" + id + "/payments";

        assertThat(code(post(pay, cashier, cash("150.00", "150.00", key())))).isEqualTo("NO_OPEN_SHIFT");
        openShift(cashier, "0");
        assertThat(code(post(pay, cashier, cash("150.00", "150.00", key())))).isEqualTo("INVOICE_NOT_ISSUED");
        data(post("/api/v1/billing/invoices/" + id + "/issue", cashier, null));

        assertThat(code(post(pay, cashier, cash("150.00", "100.00", key())))).isEqualTo("TENDERED_SHORT");
        Map<String, Object> noTendered = new HashMap<>(cash("150.00", "1", key()));
        noTendered.remove("tendered");
        assertThat(code(post(pay, cashier, noTendered))).isEqualTo("TENDERED_SHORT");
        assertThat(code(post(pay, cashier, Map.of("method", "BANK_TRANSFER", "amount", "150.00", "idempotencyKey",
                key())))).isEqualTo("REFERENCE_REQUIRED");
        assertThat(code(post(pay, cashier, cash("0.005", "1", key())))).isEqualTo("VALIDATION_FAILED");
        assertThat(post(pay, clerk, cash("150.00", "150.00", key())).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> telebirr = post(pay, cashier, Map.of("method", "TELEBIRR", "amount", "150.00",
                "idempotencyKey", key()));
        assertThat(code(telebirr)).isEqualTo("PAYMENT_CHANNEL_UNAVAILABLE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE invoice_id = ?::uuid", Integer.class, id))
                .isZero();

        // The same attempt sent twice is answered with the first receipt, and the money is taken once.
        String k = key();
        JsonNode receipt = data(post(pay, cashier, cash("50.00", "100.00", k)));
        JsonNode repeat = data(post(pay, cashier, cash("50.00", "100.00", k)));
        assertThat(repeat.get("paymentId").asText()).isEqualTo(receipt.get("paymentId").asText());
        assertThat(repeat.get("receiptNumber").asText()).isEqualTo(receipt.get("receiptNumber").asText());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE invoice_id = ?::uuid", Integer.class, id))
                .isEqualTo(1);
        assertThat(data(get("/api/v1/billing/invoices/" + id, cashier)).get("paid").decimalValue())
                .isEqualByComparingTo("50.00");
        assertThat(code(post(pay, cashier, cash("60.00", "100.00", k)))).isEqualTo("IDEMPOTENCY_KEY_REUSED");

        assertThatThrownBy(() -> jdbc.update("UPDATE payments SET amount = 1 WHERE invoice_id = ?::uuid", id))
                .hasMessageContaining("kept as written");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM payments WHERE invoice_id = ?::uuid", id))
                .hasMessageContaining("kept as written");
    }

    @Test
    @DisplayName("A shift closes with the counted cash; a difference needs the cashier's explanation")
    void shiftReconciliation() {
        price("CBC", "Complete blood count", "150.00");
        UUID patient = PATIENTS.patient("ACTIVE", "F", 40);
        UUID encounter = UUID.randomUUID();
        labOrdered(UUID.randomUUID(), encounter, patient, "CBC", "Complete blood count");
        String id = invoiceOf(encounter);
        data(post("/api/v1/billing/invoices/" + id + "/issue", cashier, null));

        assertThat(data(get("/api/v1/billing/shifts/current", cashier)).isNull()).isTrue();
        JsonNode shift = openShift(cashier, "200.00");
        assertThat(code(post("/api/v1/billing/shifts", cashier, Map.of("counterName", "Counter 2", "openingFloat",
                "0")))).isEqualTo("SHIFT_ALREADY_OPEN");
        String shiftId = shift.get("id").asText();
        data(post("/api/v1/billing/invoices/" + id + "/payments", cashier, cash("100.00", "100.00", key())));
        data(post("/api/v1/billing/invoices/" + id + "/payments", cashier,
                Map.of("method", "BANK_TRANSFER", "amount", "50.00", "reference", "CBE-9", "idempotencyKey", key())));

        JsonNode current = data(get("/api/v1/billing/shifts/current", cashier));
        assertThat(current.get("cashTaken").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(current.get("expectedCash").decimalValue()).isEqualByComparingTo("300.00");

        assertThat(get("/api/v1/billing/shifts/" + shiftId, cashier2).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(post("/api/v1/billing/shifts/" + shiftId + "/close", cashier2, Map.of("countedCash", "300.00"))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ResponseEntity<String> noNote = post("/api/v1/billing/shifts/" + shiftId + "/close", cashier,
                Map.of("countedCash", "290.00"));
        assertThat(code(noNote)).isEqualTo("VARIANCE_NOTE_REQUIRED");
        assertThat(read(noNote).path("error").path("message").asText()).contains("300.00").contains("-10.00");

        JsonNode closed = data(post("/api/v1/billing/shifts/" + shiftId + "/close", cashier,
                Map.of("countedCash", "290.00", "note", "Change given twice to one patient")));
        assertThat(closed.get("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.get("variance").decimalValue()).isEqualByComparingTo("-10.00");
        assertThat(code(post("/api/v1/billing/invoices/" + id + "/payments", cashier, cash("1.00", "1.00", key()))))
                .isEqualTo("NO_OPEN_SHIFT");

        JsonNode report = data(get("/api/v1/billing/shifts/" + shiftId, supervisor));
        assertThat(report.get("payments")).hasSize(2);
        assertThat(report.get("shift").get("totals").toString()).contains("BANK_TRANSFER").contains("CASH");
        assertThat(data(get("/api/v1/billing/shifts", supervisor)).toString()).contains(shiftId);
        assertThat(get("/api/v1/billing/shifts", cashier).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // A drawer that balances needs no note.
        JsonNode next = openShift(cashier, "50.00");
        assertThat(data(post("/api/v1/billing/shifts/" + next.get("id").asText() + "/close", cashier,
                Map.of("countedCash", "50.00"))).get("variance").decimalValue()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("Counter charges use today's price at this branch; other branches and roles cannot reach the invoice")
    void counterChargesAndAccess() {
        price("CONSULT-GP", "General consultation", "150.00");
        price("CONSULT-GP", "General consultation", bole, "120.00", LocalDate.of(2026, 6, 1), null);
        UUID patient = PATIENTS.patient("ACTIVE", "M", 61);

        JsonNode services = data(get("/api/v1/billing/services", cashier));
        assertThat(services).hasSize(1);
        assertThat(services.get(0).get("unitPrice").decimalValue()).isEqualByComparingTo("120.00");
        assertThat(services.get(0).get("priceLevel").asText()).isEqualTo("FACILITY");

        JsonNode walkIn = data(post("/api/v1/billing/invoices", clerk, Map.of("patientId", patient.toString())));
        String id = walkIn.get("id").asText();
        assertThat(data(post("/api/v1/billing/invoices", clerk, Map.of("patientId", patient.toString())))
                .get("id").asText()).isEqualTo(id);
        JsonNode charged = data(post("/api/v1/billing/invoices/" + id + "/charges", clerk,
                Map.of("serviceCode", "CONSULT-GP", "quantity", "1")));
        assertThat(charged.get("total").decimalValue()).isEqualByComparingTo("120.00");
        assertThat(charged.get("lines").get(0).get("addedByName").asText()).isEqualTo("Selam Girma");
        assertThat(code(post("/api/v1/billing/invoices/" + id + "/charges", clerk,
                Map.of("serviceCode", "XRAY-CHEST", "quantity", "1")))).isEqualTo("TARIFF_NOT_FOUND");

        assertThat(get("/api/v1/billing/invoices/" + id, piassaCashier).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/api/v1/billing/invoices/" + id, nurse).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get("/api/v1/billing/invoices/" + id, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        UUID elsewhere = PATIENTS.atAnotherBranch();
        assertThat(post("/api/v1/billing/invoices", clerk, Map.of("patientId", elsewhere.toString()))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        UUID deceased = PATIENTS.patient("DECEASED", "M", 80);
        assertThat(code(post("/api/v1/billing/invoices", clerk, Map.of("patientId", deceased.toString()))))
                .isEqualTo("PATIENT_DECEASED");

        // A visit already billed to one patient is not opened for another.
        UUID encounter = UUID.randomUUID();
        labOrdered(UUID.randomUUID(), encounter, patient, "CONSULT-GP", null);
        UUID other = PATIENTS.patient("ACTIVE", "F", 30);
        assertThat(code(post("/api/v1/billing/invoices", clerk, Map.of("patientId", other.toString(),
                "encounterId", encounter.toString())))).isEqualTo("ENCOUNTER_ELSEWHERE");
        // A charge that arrived without a name takes the tariff's.
        assertThat(data(get("/api/v1/billing/invoices/" + invoiceOf(encounter), clerk)).get("lines").get(0)
                .get("description").asText()).isEqualTo("General consultation");
    }
}
