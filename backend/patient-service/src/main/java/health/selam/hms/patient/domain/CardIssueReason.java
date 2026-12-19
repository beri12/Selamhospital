package health.selam.hms.patient.domain;

/** Why a card was printed. Only the first card is FIRST; every later one is a replacement and says why. */
public enum CardIssueReason {
    FIRST,
    LOST,
    DAMAGED,
    DETAILS_CHANGED
}
