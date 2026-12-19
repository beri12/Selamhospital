package health.selam.hms.patient.domain;

/**
 * MRN is local to a facility. MASTER is the group wide identifier that links a
 * person across branches. FAYDA is the Ethiopian national identity number.
 */
public enum IdentifierType {
    MRN,
    MASTER,
    FAYDA,
    PASSPORT,
    INSURANCE_MEMBER,
    LEGACY_PAPER
}
