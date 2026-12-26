package health.selam.hms.identity.domain;

import java.util.Set;

/**
 * The roles every organisation starts with, and the permissions each holds by
 * default. An organisation administrator can change a role's permissions
 * afterwards; these are only the starting point.
 *
 * {@link #rank} decides who may grant what: an administrator can only grant a
 * role ranked below their own highest administrative role, which stops a
 * hospital administrator from making themselves an organisation administrator.
 */
public enum SystemRole {

    SUPER_ADMIN("Platform super administrator", false, 100, Set.of("*")),
    ORG_ADMIN("Organisation administrator", false, 90, Set.of(
            "user.read", "user.manage", "role.manage", "facility.manage", "audit.read", "report.read")),
    HOSPITAL_ADMIN("Hospital administrator", false, 80, Set.of(
            "user.read", "user.manage", "facility.manage", "tariff.manage", "patient.read", "patient.merge",
            "schedule.manage", "report.read", "admission.manage", "ward.manage", "imaging.catalogue.manage")),
    BRANCH_ADMIN("Branch administrator", false, 70, Set.of("user.read", "user.manage", "patient.read",
            "schedule.manage", "report.read", "admission.manage")),
    DOCTOR("Doctor", true, 10, Set.of(
            "patient.read", "patient.register", "triage.record", "encounter.document", "encounter.sign",
            "order.place", "prescription.write", "queue.call", "admission.request", "observation.record")),
    MEDICAL_DIRECTOR("Medical director", true, 10, Set.of(
            "patient.read", "patient.register", "triage.record", "encounter.document", "encounter.sign",
            "order.place", "prescription.write", "queue.call", "access.review", "admission.request", "observation.record")),
    NURSE("Nurse", true, 10, Set.of("patient.read", "patient.register", "triage.record", "encounter.document",
            "queue.call", "lab.collect", "admission.manage", "observation.record", "medication.administer")),
    RECEPTIONIST("Receptionist", false, 10, Set.of(
            "patient.read", "patient.register", "patient.update", "appointment.manage", "queue.manage")),
    MEDICAL_RECORDS("Medical records officer", false, 10, Set.of(
            "patient.read", "patient.update", "patient.merge")),
    PHARMACIST("Pharmacist", true, 10, Set.of("patient.read", "pharmacy.dispense", "stock.manage",
            "formulary.manage")),
    LAB_TECHNICIAN("Laboratory technician", true, 10, Set.of("patient.read", "lab.collect", "lab.process")),
    PATHOLOGIST("Pathologist", true, 10, Set.of("patient.read", "lab.collect", "lab.process", "lab.verify",
            "lab.catalogue.manage")),
    RADIOLOGIST("Radiologist", true, 10, Set.of("patient.read", "imaging.perform", "imaging.report",
            "imaging.catalogue.manage")),
    RADIOGRAPHER("Radiographer", true, 10, Set.of("patient.read", "imaging.perform")),
    CASHIER("Cashier", false, 10, Set.of("patient.read", "billing.invoice", "billing.collect")),
    ACCOUNTANT("Accountant", false, 10, Set.of("billing.invoice", "billing.approve", "tariff.manage", "report.read")),
    INSURANCE_OFFICER("Insurance officer", false, 10, Set.of("patient.read", "insurance.manage", "billing.invoice")),
    INVENTORY_OFFICER("Inventory officer", false, 10, Set.of("stock.manage")),
    PROCUREMENT_OFFICER("Procurement officer", false, 10, Set.of("procurement.manage", "stock.manage")),
    HR_OFFICER("HR officer", false, 10, Set.of("hr.manage", "user.read")),
    AUDITOR("Auditor", false, 10, Set.of("audit.read", "report.read", "user.read")),
    PATIENT("Patient", false, 0, Set.of("self.records.read")),
    GUARDIAN("Guardian", false, 0, Set.of("self.records.read"));

    private final String displayName;
    private final boolean clinical;
    private final int rank;
    private final Set<String> defaultPermissions;

    SystemRole(String displayName, boolean clinical, int rank, Set<String> defaultPermissions) {
        this.displayName = displayName;
        this.clinical = clinical;
        this.rank = rank;
        this.defaultPermissions = defaultPermissions;
    }

    public String displayName() { return displayName; }
    public boolean clinical() { return clinical; }
    public int rank() { return rank; }
    public Set<String> defaultPermissions() { return defaultPermissions; }

    public static int rankOf(String code) {
        try {
            return valueOf(code).rank;
        } catch (IllegalArgumentException e) {
            return 10; // a custom role ranks as an ordinary staff role
        }
    }
}
