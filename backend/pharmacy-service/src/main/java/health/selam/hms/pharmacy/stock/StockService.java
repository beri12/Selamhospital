package health.selam.hms.pharmacy.stock;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import health.selam.hms.pharmacy.PharmacyDay;
import health.selam.hms.pharmacy.PharmacyRules;
import health.selam.hms.pharmacy.formulary.FormularyDtos.MedicineView;
import health.selam.hms.pharmacy.formulary.FormularyStore;
import health.selam.hms.pharmacy.stock.StockDtos.AdjustmentRequest;
import health.selam.hms.pharmacy.stock.StockDtos.ReceiptRequest;
import health.selam.hms.pharmacy.stock.StockDtos.RecallRequest;
import health.selam.hms.pharmacy.stock.StockDtos.StockLine;
import health.selam.hms.pharmacy.stock.StockStore.Batch;
import health.selam.hms.pharmacy.stock.StockStore.StockRow;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stock at the facility's pharmacy, by batch. Receipts, corrections and
 * recalls each leave a movement in the ledger; a controlled medicine also
 * leaves a line in the controlled register with the running balance.
 */
@Service
public class StockService {

    public static final int EXPIRY_WARNING_DAYS = 90;
    private static final String CLOSED = "This facility is closed, so its pharmacy stock cannot change.";

    private final StockStore store;
    private final Ledger ledger;
    private final FormularyStore formulary;
    private final PharmacyDay day;

    public StockService(StockStore store, Ledger ledger, FormularyStore formulary, PharmacyDay day) {
        this.store = store;
        this.ledger = ledger;
        this.formulary = formulary;
        this.day = day;
    }

    @Transactional(readOnly = true)
    public List<StockLine> levels(UUID medicineId) {
        TenantContext.Principal p = Workplace.require();
        PharmacyDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        return store.levels(p.organizationId(), p.facilityId(), medicineId).stream()
                .map(r -> new StockLine(r.stockId(), r.medicineId(), r.code(), r.name(), r.unit(), r.controlled(),
                        r.batchId(), r.batchNumber(), r.expiry(), r.status(), r.available(),
                        !r.expiry().isAfter(today.date()),
                        PharmacyRules.expiringSoon(r.expiry(), today.date(), EXPIRY_WARNING_DAYS)))
                .toList();
    }

    @Transactional
    @Audited(action = "STOCK_RECEIVE", resourceType = "pharmacy_stock")
    public StockLine receive(ReceiptRequest r) {
        TenantContext.Principal p = Workplace.require();
        PharmacyDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        MedicineView m = formulary.find(p.organizationId(), r.medicineId()).orElseThrow(() ->
                new NotFoundException("MEDICINE_NOT_FOUND", "No medicine with that identifier."));
        if (!m.active()) {
            throw new ConflictException("MEDICINE_INACTIVE", m.displayName() + " is no longer in the formulary.");
        }
        if (!r.expiryDate().isAfter(today.date())) {
            throw new DomainException("BATCH_EXPIRED", "Batch " + r.batchNumber() + " has expired. Expired stock is "
                    + "not received into the pharmacy.", HttpStatus.UNPROCESSABLE_ENTITY);
        }
        String batchNumber = r.batchNumber().trim();
        Batch batch = store.ensureBatch(p.organizationId(), m.id(), batchNumber, r.expiryDate(), r.unitCost());
        if (!batch.expiry().equals(r.expiryDate())) {
            throw new ConflictException("BATCH_EXPIRY_MISMATCH", "Batch " + batchNumber + " is already recorded with "
                    + "expiry " + batch.expiry() + ". Check the box: one batch has one expiry date.");
        }
        if (!"ACTIVE".equals(batch.status())) {
            throw new ConflictException("BATCH_NOT_ACTIVE", "Batch " + batchNumber + " is " + batch.status()
                    .toLowerCase() + " and cannot be received.");
        }
        StockRow row = store.lockForBatch(p.facilityId(), batch.id());
        move(p, today, m.id(), m.controlled(), row, r.quantity(), "RECEIPT", null);
        return line(p, row.id());
    }

    @Transactional
    @Audited(action = "STOCK_ADJUST", resourceType = "pharmacy_stock")
    public StockLine adjust(UUID stockId, AdjustmentRequest r) {
        TenantContext.Principal p = Workplace.require();
        PharmacyDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        StockRow row = store.lock(p.facilityId(), stockId).orElseThrow(() ->
                new NotFoundException("STOCK_NOT_FOUND", "No stock with that identifier at this facility."));
        if (r.change().signum() == 0) {
            throw new DomainException("NO_CHANGE", "Enter how many to add or remove.", HttpStatus.BAD_REQUEST);
        }
        if (row.available().add(r.change()).signum() < 0) {
            throw new ConflictException("STOCK_BELOW_ZERO", "Only " + row.available().stripTrailingZeros()
                    .toPlainString() + " are recorded in this batch; a correction cannot take it below zero.");
        }
        move(p, today, row.medicineId(), row.controlled(), row, r.change(), "ADJUSTMENT", r.reason().trim());
        return line(p, row.id());
    }

    @Transactional
    @Audited(action = "BATCH_RECALL", resourceType = "medicine_batch")
    public void recall(UUID batchId, RecallRequest r) {
        TenantContext.Principal p = Workplace.require();
        PharmacyDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        Batch batch = store.batchById(p.organizationId(), batchId).orElseThrow(() ->
                new NotFoundException("BATCH_NOT_FOUND", "No batch with that identifier."));
        if ("RECALLED".equals(batch.status())) {
            throw new ConflictException("BATCH_ALREADY_RECALLED", "Batch " + batch.batchNumber() + " is already "
                    + "recalled.");
        }
        store.recall(batch.id(), p.userId(), r.reason().trim(), today.now());
    }

    private void move(TenantContext.Principal p, PharmacyDay.Today today, UUID medicineId, boolean controlled,
                      StockRow row, BigDecimal change, String type, String reason) {
        BigDecimal before = controlled ? ledger.balance(p.facilityId(), medicineId) : BigDecimal.ZERO;
        store.change(row.id(), change, today.now());
        ledger.record(new Ledger.Entry(p.organizationId(), p.facilityId(), medicineId, controlled, row.batchId(),
                type, change, reason, null, null, p.userId(), Workplace.signedInName(), null, today.now()), before);
    }

    private StockLine line(TenantContext.Principal p, UUID stockId) {
        PharmacyDay.Today today = day.at(p.organizationId(), p.facilityId(), CLOSED);
        return store.levels(p.organizationId(), p.facilityId(), null).stream()
                .filter(l -> l.stockId().equals(stockId)).findFirst()
                .map(r -> new StockLine(r.stockId(), r.medicineId(), r.code(), r.name(), r.unit(), r.controlled(),
                        r.batchId(), r.batchNumber(), r.expiry(), r.status(), r.available(),
                        !r.expiry().isAfter(today.date()),
                        PharmacyRules.expiringSoon(r.expiry(), today.date(), EXPIRY_WARNING_DAYS)))
                .orElse(null);
    }
}
