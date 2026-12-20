package health.selam.hms.billing.cashier;

import health.selam.hms.billing.BillingDay;
import health.selam.hms.billing.BillingRules;
import health.selam.hms.billing.NumberSequence;
import health.selam.hms.billing.cashier.CashierDtos.CloseShiftRequest;
import health.selam.hms.billing.cashier.CashierDtos.MethodTotal;
import health.selam.hms.billing.cashier.CashierDtos.OpenShiftRequest;
import health.selam.hms.billing.cashier.CashierDtos.PaymentRequest;
import health.selam.hms.billing.cashier.CashierDtos.ReceiptView;
import health.selam.hms.billing.cashier.CashierDtos.ShiftReport;
import health.selam.hms.billing.cashier.CashierDtos.ShiftView;
import health.selam.hms.billing.cashier.CashierStore.Payment;
import health.selam.hms.billing.cashier.CashierStore.Shift;
import health.selam.hms.billing.invoices.InvoiceDtos.LineView;
import health.selam.hms.billing.invoices.Clearance;
import health.selam.hms.billing.invoices.InvoiceService;
import health.selam.hms.billing.invoices.InvoiceStore;
import health.selam.hms.billing.invoices.InvoiceStore.Invoice;
import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.facility.FacilityReference;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.common.patient.PatientDirectory;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Money taken at the counter. Every payment is taken in the cashier's open
 * shift and gets a receipt; a payment once recorded is kept as taken. At the
 * end of the shift the cashier counts the drawer, and a difference from what
 * the drawer should hold is recorded with the cashier's explanation.
 */
@Service
public class CashierService {

    private static final String CLOSED = "This facility is closed, so its counter cannot take payments.";

    private final CashierStore store;
    private final InvoiceStore invoices;
    private final InvoiceService invoiceViews;
    private final NumberSequence numbers;
    private final PatientDirectory patients;
    private final OutboxRecorder outbox;
    private final BillingDay day;
    private final FacilityReferences facilities;
    private final Clearance clearance;
    private final Map<String, PaymentProvider> providers = new LinkedHashMap<>();

    public CashierService(CashierStore store, InvoiceStore invoices, InvoiceService invoiceViews,
                          NumberSequence numbers, PatientDirectory patients, OutboxRecorder outbox, BillingDay day,
                          FacilityReferences facilities, List<PaymentProvider> providers, Clearance clearance) {
        this.clearance = clearance;
        this.store = store;
        this.invoices = invoices;
        this.invoiceViews = invoiceViews;
        this.numbers = numbers;
        this.patients = patients;
        this.outbox = outbox;
        this.day = day;
        this.facilities = facilities;
        providers.forEach(p -> this.providers.put(p.name(), p));
    }

    // Shifts

    @Transactional(readOnly = true)
    public Optional<ShiftView> currentShift() {
        TenantContext.Principal p = Workplace.require();
        return store.openShiftOf(p.organizationId(), p.facilityId(), p.userId()).map(this::view);
    }

    @Transactional
    @Audited(action = "CASHIER_SHIFT_OPEN", resourceType = "cashier_shift")
    public ShiftView openShift(OpenShiftRequest request) {
        TenantContext.Principal p = Workplace.require();
        BillingDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        UUID id = UUID.randomUUID();
        if (!store.openShift(id, p.organizationId(), p.facilityId(), request.counterName().trim(), p.userId(),
                Workplace.signedInName(), request.openingFloat(), today.now())) {
            throw new ConflictException("SHIFT_ALREADY_OPEN", "You already have a shift open here. Close it first.");
        }
        return view(store.findShift(p.organizationId(), p.facilityId(), id).orElseThrow());
    }

    /**
     * Closes a shift with the counted cash. The cashier who opened it closes it,
     * or a supervisor with billing approval.
     */
    @Transactional
    @Audited(action = "CASHIER_SHIFT_CLOSE", resourceType = "cashier_shift")
    public ShiftView closeShift(UUID id, CloseShiftRequest request) {
        TenantContext.Principal p = Workplace.require();
        Shift shift = store.lockShift(p.organizationId(), p.facilityId(), id).orElseThrow(CashierService::shiftNotFound);
        requireOwnOrSupervisor(p, shift);
        if (!shift.open()) {
            throw new ConflictException("SHIFT_CLOSED", "This shift was closed already.");
        }
        BigDecimal expected = BillingRules.expectedCash(shift.openingFloat(), cashTaken(store.totals(shift.id())));
        BigDecimal variance = request.countedCash().subtract(expected);
        String note = request.note() == null || request.note().isBlank() ? null : request.note().trim();
        if (variance.signum() != 0 && note == null) {
            throw new DomainException("VARIANCE_NOTE_REQUIRED", "The drawer should hold " + plain(expected)
                    + " and you counted " + plain(request.countedCash()) + ". Say what explains the difference of "
                    + plain(variance) + ".", HttpStatus.BAD_REQUEST);
        }
        store.closeShift(shift.id(), request.countedCash(), expected, variance, note, p.userId(),
                Workplace.signedInName(), day.now());

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("shiftId", shift.id().toString());
        event.put("organizationId", p.organizationId().toString());
        event.put("facilityId", p.facilityId().toString());
        event.put("cashierId", shift.openedBy().toString());
        event.put("openingFloat", BillingRules.money(shift.openingFloat()).toPlainString());
        event.put("expectedCash", BillingRules.money(expected).toPlainString());
        event.put("countedCash", BillingRules.money(request.countedCash()).toPlainString());
        event.put("variance", BillingRules.money(variance).toPlainString());
        event.put("closedAt", day.now().toString());
        outbox.record(InvoiceService.AGGREGATE, shift.id(), "CashierShiftClosed", 1, event, p.organizationId(),
                p.facilityId());
        return view(store.findShift(p.organizationId(), p.facilityId(), id).orElseThrow());
    }

    @Transactional(readOnly = true)
    @Audited(action = "CASHIER_SHIFT_READ", resourceType = "cashier_shift")
    public ShiftReport report(UUID id) {
        TenantContext.Principal p = Workplace.require();
        Shift shift = store.findShift(p.organizationId(), p.facilityId(), id).orElseThrow(CashierService::shiftNotFound);
        requireOwnOrSupervisor(p, shift);
        var payments = store.shiftPayments(shift.id());
        String currency = payments.stream().map(CashierDtos.ShiftPayment::currency).findFirst().orElse(null);
        return new ShiftReport(view(shift), currency, payments);
    }

    /** The facility's recent shifts, for a supervisor reconciling the counters. */
    @Transactional(readOnly = true)
    public List<ShiftView> recentShifts() {
        TenantContext.Principal p = Workplace.require();
        return store.recentShifts(p.organizationId(), p.facilityId(), 50).stream().map(this::view).toList();
    }

    // Payments

    @Transactional
    @Audited(action = "PAYMENT_TAKE", resourceType = "invoice")
    public ReceiptView pay(UUID invoiceId, PaymentRequest request) {
        TenantContext.Principal p = Workplace.require();
        BillingDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        // The invoice is locked first: a payment sent twice at once is answered once, then repeated.
        Invoice invoice = invoices.lock(p.organizationId(), p.facilityId(), invoiceId)
                .orElseThrow(() -> new NotFoundException("INVOICE_NOT_FOUND", "No invoice with that identifier here."));
        patients.requireVisible(invoice.patientId());
        Optional<Payment> earlier = store.byIdempotencyKey(request.idempotencyKey());
        if (earlier.isPresent()) {
            Payment e = earlier.get();
            if (!e.invoiceId().equals(invoice.id()) || !e.organizationId().equals(p.organizationId())
                    || e.amount().compareTo(request.amount()) != 0 || !e.method().equals(request.method())) {
                throw new ConflictException("IDEMPOTENCY_KEY_REUSED", "That payment key was used for a different "
                        + "payment. Start a new payment.");
            }
            return receipt(e);
        }
        Shift shift = store.lockOpenShiftOf(p.organizationId(), p.facilityId(), p.userId())
                .orElseThrow(() -> new ConflictException("NO_OPEN_SHIFT", "Open your shift before taking payments."));
        switch (invoice.status()) {
            case "ISSUED", "PART_PAID" -> { }
            case "OPEN" -> throw new ConflictException("INVOICE_NOT_ISSUED", "Issue the invoice before taking payment.");
            case "PAID" -> throw new ConflictException("INVOICE_PAID", "Invoice " + invoice.invoiceNumber()
                    + " is paid in full.");
            default -> throw new ConflictException("INVOICE_NOT_PAYABLE", "Invoice " + invoice.invoiceNumber()
                    + " is " + invoice.status().toLowerCase() + ".");
        }
        BigDecimal amount = request.amount();
        if (!BillingRules.isPayable(amount)) {
            throw new DomainException("AMOUNT_INVALID", "Pay a positive amount in whole cents.", HttpStatus.BAD_REQUEST);
        }
        if (amount.compareTo(invoice.outstanding()) > 0) {
            throw new ConflictException("OVERPAYMENT", "Only " + plain(invoice.outstanding()) + " " + invoice.currency()
                    + " is outstanding on invoice " + invoice.invoiceNumber() + ".");
        }
        BigDecimal tendered = null;
        BigDecimal change = null;
        String reference = request.reference() == null || request.reference().isBlank() ? null
                : request.reference().trim();
        switch (request.method()) {
            case "CASH" -> {
                if (request.tendered() == null || request.tendered().compareTo(amount) < 0) {
                    throw new DomainException("TENDERED_SHORT", "Enter the cash handed over; it must cover "
                            + plain(amount) + ".", HttpStatus.BAD_REQUEST);
                }
                tendered = request.tendered();
                change = BillingRules.change(tendered, amount);
                reference = null;
            }
            case "BANK_TRANSFER" -> {
                if (reference == null) {
                    throw new DomainException("REFERENCE_REQUIRED", "Enter the bank's transfer reference.",
                            HttpStatus.BAD_REQUEST);
                }
            }
            default -> {
                PaymentProvider provider = providers.get(request.method());
                PaymentProvider.Outcome outcome = provider == null
                        ? new PaymentProvider.Outcome(PaymentProvider.Status.UNAVAILABLE, null)
                        : provider.charge(amount, invoice.currency(), invoice.invoiceNumber(), request.idempotencyKey());
                switch (outcome.status()) {
                    case UNAVAILABLE -> throw new ConflictException("PAYMENT_CHANNEL_UNAVAILABLE",
                            label(request.method()) + " is not connected at this facility. Nothing was charged; "
                                    + "take the payment another way.");
                    case PENDING -> throw new ConflictException("PAYMENT_PENDING", label(request.method())
                            + " has not confirmed the payment. Do not take it again until it is confirmed.");
                    case SUCCEEDED -> reference = outcome.providerReference();
                }
            }
        }
        String receiptNumber = numbers.next(today.facility(), NumberSequence.RECEIPT, today.date().getYear());
        Payment payment = new Payment(UUID.randomUUID(), invoice.id(), p.organizationId(), p.facilityId(),
                request.method(), reference, request.idempotencyKey(), amount, invoice.currency(), "SUCCEEDED",
                shift.id(), p.userId(), Workplace.signedInName(), tendered, change, receiptNumber, today.now());
        store.insertPayment(payment, today.now());
        BigDecimal paid = invoice.paid().add(amount);
        String status = BillingRules.paymentStatus(invoice.total(), paid);
        invoices.paid(invoice.id(), amount, status);
        if ("PAID".equals(status)) {
            clearance.record(invoices.lockById(invoice.id()), Clearance.PAID, null, Workplace.signedInName(),
                    today.now());
        }

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("paymentId", payment.id().toString());
        event.put("receiptNumber", receiptNumber);
        event.put("invoiceId", invoice.id().toString());
        event.put("organizationId", p.organizationId().toString());
        event.put("facilityId", p.facilityId().toString());
        event.put("patientId", invoice.patientId().toString());
        event.put("method", request.method());
        event.put("amount", BillingRules.money(amount).toPlainString());
        event.put("currency", invoice.currency());
        event.put("shiftId", shift.id().toString());
        event.put("paidAt", today.now().toString());
        outbox.record(InvoiceService.AGGREGATE, invoice.id(), "PaymentReceived", 1, event, p.organizationId(),
                p.facilityId());
        return receipt(payment);
    }

    @Transactional(readOnly = true)
    @Audited(action = "RECEIPT_READ", resourceType = "payment")
    public ReceiptView receipt(UUID paymentId) {
        TenantContext.Principal p = Workplace.require();
        Payment payment = store.findPayment(p.organizationId(), p.facilityId(), paymentId)
                .orElseThrow(() -> new NotFoundException("PAYMENT_NOT_FOUND", "No payment with that identifier here."));
        return receipt(payment);
    }

    private ReceiptView receipt(Payment payment) {
        Invoice invoice = invoices.find(payment.organizationId(), payment.facilityId(), payment.invoiceId()).orElseThrow();
        patients.requireVisible(invoice.patientId());
        FacilityReference f = facilities.find(payment.organizationId(), payment.facilityId()).orElseThrow();
        Shift shift = store.findShift(payment.organizationId(), payment.facilityId(), payment.shiftId()).orElseThrow();
        BigDecimal paidToDate = store.paidThrough(invoice.id(), payment.paidAt(), payment.receiptNumber());
        List<LineView> lines = invoiceViews.view(invoice).lines();
        return new ReceiptView(payment.id(), payment.receiptNumber(), f.name(), f.code(), invoice.id(),
                invoice.invoiceNumber(), invoice.patientId(), payment.method(), payment.amount(), payment.currency(),
                payment.tendered(), payment.changeGiven(), payment.providerReference(), payment.takenByName(),
                shift.counterName(), payment.paidAt(), invoice.total(), paidToDate, invoice.total().subtract(paidToDate),
                lines);
    }

    private ShiftView view(Shift s) {
        List<MethodTotal> totals = store.totals(s.id());
        BigDecimal cash = cashTaken(totals);
        BigDecimal expected = s.open() ? BillingRules.expectedCash(s.openingFloat(), cash) : s.expectedCash();
        return new ShiftView(s.id(), s.counterName(), s.openedBy(), s.openedByName(), s.openedAt(), s.openingFloat(),
                s.open() ? "OPEN" : "CLOSED", totals, cash, expected, s.countedCash(), s.variance(), s.varianceNote(),
                s.closedByName(), s.closedAt());
    }

    private static BigDecimal cashTaken(List<MethodTotal> totals) {
        return totals.stream().filter(t -> "CASH".equals(t.method())).map(MethodTotal::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static void requireOwnOrSupervisor(TenantContext.Principal p, Shift shift) {
        if (!shift.openedBy().equals(p.userId()) && !hasPermission("billing.approve")) {
            throw new AccessDeniedDomainException("Only the cashier who opened this shift, or a supervisor, can see "
                    + "or close it.");
        }
    }

    private static boolean hasPermission(String permission) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch(("PERM_" + permission)::equals);
    }

    private static String label(String method) {
        return switch (method) {
            case "TELEBIRR" -> "Telebirr";
            default -> method.toLowerCase().replace('_', ' ');
        };
    }

    private static String plain(BigDecimal value) {
        return value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private static NotFoundException shiftNotFound() {
        return new NotFoundException("SHIFT_NOT_FOUND", "No shift with that identifier here.");
    }
}
