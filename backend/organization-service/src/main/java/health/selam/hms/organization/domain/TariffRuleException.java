package health.selam.hms.organization.domain;

/** A tariff rule was broken. The service layer turns this into the right HTTP status. */
public class TariffRuleException extends RuntimeException {

    private final String code;

    public TariffRuleException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
