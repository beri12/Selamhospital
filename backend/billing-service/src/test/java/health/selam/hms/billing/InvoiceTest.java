package health.selam.hms.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import health.selam.hms.billing.domain.Invoice;
import health.selam.hms.billing.domain.InvoiceLine;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InvoiceTest {

    private Invoice newInvoice() {
        return Invoice.open(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), "INV-2026-004417", "ETB");
    }

    private InvoiceLine line(String code, String description, String qty, String price, String coverage) {
        return new InvoiceLine(UUID.randomUUID(), code, description, "ENCOUNTER", UUID.randomUUID(),
                new BigDecimal(qty), new BigDecimal(price), new BigDecimal(coverage), BigDecimal.ZERO);
    }

    @Test
    @DisplayName("Totals are computed from the lines, with the insurer share taken off the patient share")
    void totalsAreComputedFromLines() {
        Invoice invoice = newInvoice();
        invoice.addLine(line("CONS-001", "Consultation", "1", "300.00", "80"));
        invoice.addLine(line("LAB-114", "Urea and electrolytes", "1", "420.00", "80"));

        assertThat(invoice.getSubtotal()).isEqualByComparingTo("720.00");
        assertThat(invoice.getCoveredTotal()).isEqualByComparingTo("576.00");
        assertThat(invoice.getPatientTotal()).isEqualByComparingTo("144.00");
    }

    @Test
    @DisplayName("An invoice with no lines cannot be issued")
    void emptyInvoiceCannotBeIssued() {
        Invoice invoice = newInvoice();
        assertThatThrownBy(invoice::issue)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no lines");
    }

    @Test
    @DisplayName("A part payment leaves the invoice part paid and the balance correct")
    void partPayment() {
        Invoice invoice = newInvoice();
        invoice.addLine(line("CONS-001", "Consultation", "1", "300.00", "0"));
        invoice.issue();
        invoice.applyPayment(new BigDecimal("100.00"));

        assertThat(invoice.getStatus()).isEqualTo("PART_PAID");
        assertThat(invoice.outstanding()).isEqualByComparingTo("200.00");
    }

    @Test
    @DisplayName("Paying the balance closes the invoice and leaves nothing outstanding")
    void fullPayment() {
        Invoice invoice = newInvoice();
        invoice.addLine(line("CONS-001", "Consultation", "1", "300.00", "0"));
        invoice.issue();
        invoice.applyPayment(new BigDecimal("300.00"));

        assertThat(invoice.getStatus()).isEqualTo("PAID");
        assertThat(invoice.outstanding()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("A line cannot be added once the invoice has been issued")
    void issuedInvoiceIsClosedToChanges() {
        Invoice invoice = newInvoice();
        invoice.addLine(line("CONS-001", "Consultation", "1", "300.00", "0"));
        invoice.issue();

        assertThatThrownBy(() -> invoice.addLine(line("LAB-101", "Full blood count", "1", "280.00", "0")))
                .isInstanceOf(IllegalStateException.class);
    }
}
