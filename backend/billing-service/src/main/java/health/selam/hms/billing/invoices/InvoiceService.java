package health.selam.hms.billing.invoices;

import health.selam.hms.billing.BillingDay;
import health.selam.hms.billing.BillingRules;
import health.selam.hms.billing.BillingRules.Tariff;
import health.selam.hms.billing.NumberSequence;
import health.selam.hms.billing.invoices.InvoiceDtos.AddChargeRequest;
import health.selam.hms.billing.invoices.InvoiceDtos.Charge;
import health.selam.hms.billing.invoices.InvoiceDtos.InvoiceSummary;
import health.selam.hms.billing.invoices.InvoiceDtos.InvoiceView;
import health.selam.hms.billing.invoices.InvoiceDtos.LineView;
import health.selam.hms.billing.invoices.InvoiceDtos.OpenInvoiceRequest;
import health.selam.hms.billing.invoices.InvoiceDtos.PricedService;
import health.selam.hms.billing.invoices.InvoiceStore.Invoice;
import health.selam.hms.billing.invoices.InvoiceStore.Line;
import health.selam.hms.billing.tariffs.TariffStore;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Charges gathered on an invoice per visit and priced from approved tariffs.
 * A charge with no approved price waits unpriced, and the invoice cannot be
 * issued until it has one: a price is never guessed. Once issued, an
 * invoice's lines no longer change; a later charge opens a new invoice.
 */
@Service
public class InvoiceService {

    public static final String AGGREGATE = "billing";
    public static final String MANUAL = "MANUAL";
    private static final Logger log = LoggerFactory.getLogger(InvoiceService.class);
    private static final String CLOSED = "This facility is closed, so it cannot bill.";
    private static final List<String> ALL = List.of("OPEN", "ISSUED", "PART_PAID", "PAID", "VOID");
    private static final Set<String> STATUSES = Set.copyOf(ALL);

    private final InvoiceStore store;
    private final TariffStore tariffs;
    private final NumberSequence numbers;
    private final PatientDirectory patients;
    private final OutboxRecorder outbox;
    private final BillingDay day;
    private final Clearance clearance;

    public InvoiceService(InvoiceStore store, TariffStore tariffs, NumberSequence numbers, PatientDirectory patients,
                          OutboxRecorder outbox, BillingDay day, Clearance clearance) {
        this.clearance = clearance;
        this.store = store;
        this.tariffs = tariffs;
        this.numbers = numbers;
        this.patients = patients;
        this.outbox = outbox;
        this.day = day;
    }

    /**
     * Bills a completed order or dispensing. A source billed before is skipped,
     * so a repeated event never charges twice.
     */
    @Transactional
    public void capture(Charge c) {
        Invoice invoice = openInvoice(c);
        Optional<Tariff> tariff = tariffs.price(c.organizationId(), c.facilityId(), c.serviceCode(), c.serviceDate());
        if (tariff.isPresent() && invoice.currency() != null && !invoice.currency().equals(tariff.get().currency())) {
            log.warn("Charge {} {} is priced in {}, its invoice {} in {}; left unpriced", c.sourceType(), c.sourceId(),
                    tariff.get().currency(), invoice.id(), invoice.currency());
            tariff = Optional.empty();
        }
        String description = c.description() != null ? c.description()
                : tariff.map(Tariff::serviceName).orElse(c.serviceCode());
        Charge named = new Charge(c.sourceType(), c.sourceId(), c.organizationId(), c.facilityId(), c.patientId(),
                c.encounterId(), c.serviceCode(), description, c.quantity(), c.serviceDate(), c.addedBy(),
                c.addedByName(), c.addedAt());
        boolean added = tariff.isPresent()
                ? store.insertLine(invoice.id(), named, tariff.get().amount(),
                        BillingRules.lineTotal(tariff.get().amount(), c.quantity()), tariff.get().id(),
                        tariff.get().currency())
                : store.insertLine(invoice.id(), named, null, null, null, null);
        if (!added) {
            log.info("{} {} was billed already; skipped", c.sourceType(), c.sourceId());
            return;
        }
        if (tariff.isEmpty()) {
            log.warn("No approved cash price for {} on {}; the charge waits unpriced on invoice {}", c.serviceCode(),
                    c.serviceDate(), invoice.id());
        }
        store.retotal(invoice.id());
    }

    /** The open invoice this charge goes on, locked. One issued in the meantime gives way to a new one. */
    private Invoice openInvoice(Charge c) {
        for (int attempt = 0; attempt < 3; attempt++) {
            UUID id = store.ensureOpen(c.organizationId(), c.facilityId(), c.patientId(), c.encounterId(),
                    c.addedAt());
            Invoice locked = store.lockById(id);
            if ("OPEN".equals(locked.status())) {
                return locked;
            }
        }
        throw new ConflictException("INVOICE_BUSY", "The invoice is being issued. Try again.");
    }

    @Transactional(readOnly = true)
    public List<InvoiceSummary> list(String status, UUID patientId) {
        TenantContext.Principal p = Workplace.require();
        List<String> statuses;
        if (status == null || status.isBlank()) {
            statuses = ALL;
        } else if ("UNPAID".equals(status)) {
            statuses = List.of("ISSUED", "PART_PAID");
        } else if (STATUSES.contains(status)) {
            statuses = List.of(status);
        } else {
            throw new DomainException("STATUS_UNKNOWN", "No invoice status " + status + ".", HttpStatus.BAD_REQUEST);
        }
        if (patientId != null) {
            patients.requireVisible(patientId);
        }
        return store.list(p.organizationId(), p.facilityId(), statuses, patientId, 100);
    }

    @Transactional(readOnly = true)
    @Audited(action = "INVOICE_READ", resourceType = "invoice")
    public InvoiceView get(UUID id) {
        TenantContext.Principal p = Workplace.require();
        Invoice invoice = store.find(p.organizationId(), p.facilityId(), id).orElseThrow(InvoiceService::notFound);
        patients.requireVisible(invoice.patientId());
        return view(invoice);
    }

    /** The visit's open invoice, or the patient's walk-in one, to add charges at the counter. */
    @Transactional
    @Audited(action = "INVOICE_OPEN", resourceType = "invoice")
    public InvoiceView open(OpenInvoiceRequest request) {
        TenantContext.Principal p = Workplace.require();
        BillingDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        patients.requireActive(request.patientId());
        if (request.encounterId() != null && encounterBilledElsewhere(p, request)) {
            throw new ConflictException("ENCOUNTER_ELSEWHERE", "That visit is billed to another patient or branch.");
        }
        UUID id = store.ensureOpen(p.organizationId(), p.facilityId(), request.patientId(), request.encounterId(),
                today.now());
        return view(store.find(p.organizationId(), p.facilityId(), id).orElseThrow());
    }

    private boolean encounterBilledElsewhere(TenantContext.Principal p, OpenInvoiceRequest request) {
        return store.encounterOwner(request.encounterId())
                .map(o -> !o.patientId().equals(request.patientId()) || !o.facilityId().equals(p.facilityId())
                        || !o.organizationId().equals(p.organizationId()))
                .orElse(false);
    }

    /** A service added at the counter, priced today. A service with no approved price cannot be added. */
    @Transactional
    @Audited(action = "INVOICE_CHARGE", resourceType = "invoice")
    public InvoiceView addCharge(UUID id, AddChargeRequest request) {
        TenantContext.Principal p = Workplace.require();
        BillingDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        Invoice invoice = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(InvoiceService::notFound);
        patients.requireActive(invoice.patientId());
        requireOpen(invoice);
        String code = request.serviceCode().trim();
        Tariff tariff = tariffs.price(p.organizationId(), p.facilityId(), code, today.date())
                .orElseThrow(() -> new ConflictException("TARIFF_NOT_FOUND", "No approved cash price for " + code
                        + " on " + today.date() + ". Ask for the price to be approved first."));
        if (invoice.currency() != null && !invoice.currency().equals(tariff.currency())) {
            throw new ConflictException("CURRENCY_MISMATCH", "This invoice is in " + invoice.currency() + "; "
                    + code + " is priced in " + tariff.currency() + ".");
        }
        BigDecimal quantity = request.quantity();
        Charge c = new Charge(MANUAL, null, p.organizationId(), p.facilityId(), invoice.patientId(),
                invoice.encounterId(), code, tariff.serviceName() == null ? code : tariff.serviceName(), quantity,
                today.date(), p.userId(), Workplace.signedInName(), today.now());
        store.insertLine(invoice.id(), c, tariff.amount(), BillingRules.lineTotal(tariff.amount(), quantity),
                tariff.id(), tariff.currency());
        store.retotal(invoice.id());
        return view(store.find(p.organizationId(), p.facilityId(), id).orElseThrow());
    }

    /**
     * Issues the invoice: what the patient is asked to pay. Charges still
     * unpriced are priced first if a tariff has since been approved; if any
     * remain unpriced, the invoice is not issued.
     */
    @Transactional
    @Audited(action = "INVOICE_ISSUE", resourceType = "invoice")
    public InvoiceView issue(UUID id) {
        TenantContext.Principal p = Workplace.require();
        BillingDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        Invoice invoice = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(InvoiceService::notFound);
        patients.requireVisible(invoice.patientId());
        requireOpen(invoice);
        List<Line> lines = store.lines(invoice.id());
        if (lines.isEmpty()) {
            throw new ConflictException("INVOICE_EMPTY", "This invoice has no charges.");
        }
        String currency = invoice.currency();
        for (Line line : lines) {
            if (!"UNPRICED".equals(line.status())) {
                continue;
            }
            Optional<Tariff> tariff = tariffs.price(p.organizationId(), p.facilityId(), line.serviceCode(),
                    line.serviceDate());
            if (tariff.isEmpty()) {
                continue;
            }
            if (currency != null && !currency.equals(tariff.get().currency())) {
                throw new ConflictException("CURRENCY_MISMATCH", line.description() + " is priced in "
                        + tariff.get().currency() + "; this invoice is in " + currency + ".");
            }
            currency = tariff.get().currency();
            store.price(line.id(), tariff.get().amount(), BillingRules.lineTotal(tariff.get().amount(),
                    line.quantity()), tariff.get().id(), tariff.get().currency());
        }
        List<Line> unpriced = store.lines(invoice.id()).stream().filter(l -> "UNPRICED".equals(l.status())).toList();
        if (!unpriced.isEmpty()) {
            String names = unpriced.stream().map(l -> l.description() + " (" + l.serviceCode() + ")")
                    .collect(Collectors.joining(", "));
            throw new ConflictException("CHARGES_UNPRICED", "No approved price for " + names
                    + ". The invoice is issued once every charge has one.");
        }
        store.retotal(invoice.id());
        Invoice totalled = store.find(p.organizationId(), p.facilityId(), id).orElseThrow();
        String number = numbers.next(today.facility(), NumberSequence.INVOICE, today.date().getYear());
        String status = BillingRules.paymentStatus(totalled.total(), BigDecimal.ZERO);
        store.issue(invoice.id(), number, status, p.userId(), Workplace.signedInName(), today.now());

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("invoiceId", invoice.id().toString());
        event.put("invoiceNumber", number);
        event.put("organizationId", p.organizationId().toString());
        event.put("facilityId", p.facilityId().toString());
        event.put("patientId", invoice.patientId().toString());
        event.put("encounterId", invoice.encounterId() == null ? null : invoice.encounterId().toString());
        event.put("total", BillingRules.money(totalled.total()).toPlainString());
        event.put("currency", totalled.currency());
        event.put("issuedAt", today.now().toString());
        outbox.record(AGGREGATE, invoice.id(), "InvoiceIssued", 1, event, p.organizationId(), p.facilityId());
        Invoice issued = store.find(p.organizationId(), p.facilityId(), id).orElseThrow();
        if ("PAID".equals(issued.status())) {
            // Nothing to pay: settled as issued.
            clearance.record(issued, Clearance.PAID, null, Workplace.signedInName(), today.now());
        }
        return view(store.find(p.organizationId(), p.facilityId(), id).orElseThrow());
    }

    /**
     * Releases the invoice's medicines to the pharmacy before payment, for a patient who cannot wait: an
     * emergency, or an admission billed later. Needs billing.approve and a reason; what is owed does not change,
     * and the invoice stays open or unpaid until it is paid.
     */
    @Transactional
    @Audited(action = "PAYMENT_DEFER", resourceType = "invoice")
    public InvoiceView defer(UUID id, String reason) {
        TenantContext.Principal p = Workplace.require();
        BillingDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        Invoice invoice = store.lock(p.organizationId(), p.facilityId(), id).orElseThrow(InvoiceService::notFound);
        patients.requireVisible(invoice.patientId());
        if ("PAID".equals(invoice.status())) {
            throw new ConflictException("INVOICE_PAID", "Invoice " + invoice.invoiceNumber()
                    + " is paid; its medicines are already released.");
        }
        if (!"OPEN".equals(invoice.status()) && !"ISSUED".equals(invoice.status())
                && !"PART_PAID".equals(invoice.status())) {
            throw new ConflictException("INVOICE_NOT_PAYABLE", "This invoice is " + invoice.status().toLowerCase()
                    + ".");
        }
        boolean medicines = store.lines(invoice.id()).stream()
                .anyMatch(l -> ChargeConsumer.PRESCRIPTION_ITEM.equals(l.sourceType()));
        if (!medicines) {
            throw new ConflictException("NOTHING_TO_RELEASE", "This invoice has no medicines waiting for payment. "
                    + "Deferring payment only releases medicines; other services do not wait on it.");
        }
        String why = reason.trim();
        int charges = clearance.record(invoice, Clearance.DEFERRED, why, Workplace.signedInName(), today.now());
        store.insertDeferral(UUID.randomUUID(), invoice, why, charges, p.userId(), Workplace.signedInName(),
                today.now());
        return view(store.find(p.organizationId(), p.facilityId(), id).orElseThrow());
    }

    /**
     * Takes back the charge for a source that will not be provided, such as a verified medicine the pharmacist
     * then rejected. Only from an open invoice: an issued one is what the patient was shown, and correcting it
     * needs a credit note, which is not built.
     */
    @Transactional
    public void withdraw(String sourceType, UUID sourceId) {
        Optional<Line> line = store.lineBySource(sourceType, sourceId);
        if (line.isEmpty()) {
            log.info("{} {} was never billed; nothing to withdraw", sourceType, sourceId);
            return;
        }
        UUID invoiceId = store.invoiceOfLine(line.get().id()).orElseThrow();
        Invoice invoice = store.lockById(invoiceId);
        if (!"OPEN".equals(invoice.status())) {
            log.warn("{} {} was withdrawn but its charge stays on issued invoice {}; it needs a credit note",
                    sourceType, sourceId, invoice.invoiceNumber());
            return;
        }
        store.deleteLine(line.get().id());
        store.retotal(invoice.id());
    }

    @Transactional(readOnly = true)
    public List<PricedService> services() {
        TenantContext.Principal p = Workplace.require();
        BillingDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        return tariffs.priced(p.organizationId(), p.facilityId(), today.date()).stream()
                .map(t -> new PricedService(t.serviceCode(), t.serviceName(), t.amount(), t.currency(),
                        t.facilityId() == null ? "ORGANIZATION" : "FACILITY"))
                .toList();
    }

    public InvoiceView view(Invoice i) {
        List<LineView> lines = store.lines(i.id()).stream().map(Line::view).toList();
        int unpriced = (int) lines.stream().filter(l -> "UNPRICED".equals(l.status())).count();
        return new InvoiceView(i.id(), i.invoiceNumber(), i.patientId(), i.encounterId(), i.status(), i.currency(),
                i.total(), i.paid(), i.outstanding(), unpriced, i.createdAt(), i.issuedAt(), i.issuedByName(), lines,
                store.payments(i.id()), store.deferrals(i.id()));
    }

    private static void requireOpen(Invoice invoice) {
        if (!"OPEN".equals(invoice.status())) {
            throw new ConflictException("INVOICE_NOT_OPEN", "Invoice " + invoice.invoiceNumber() + " is issued, so "
                    + "its charges no longer change. A new charge goes on a new invoice.");
        }
    }

    private static NotFoundException notFound() {
        return new NotFoundException("INVOICE_NOT_FOUND", "No invoice with that identifier here.");
    }
}
