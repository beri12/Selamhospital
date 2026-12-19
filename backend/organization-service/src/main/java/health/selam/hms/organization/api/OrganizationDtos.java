package health.selam.hms.organization.api;

import health.selam.hms.organization.domain.BillableService;
import health.selam.hms.organization.domain.Department;
import health.selam.hms.organization.domain.DepartmentType;
import health.selam.hms.organization.domain.Facility;
import health.selam.hms.organization.domain.FacilityType;
import health.selam.hms.organization.domain.Location;
import health.selam.hms.organization.domain.LocationType;
import health.selam.hms.organization.domain.OrganizationProfile;
import health.selam.hms.organization.domain.PayerCategory;
import health.selam.hms.organization.domain.RecordStatus;
import health.selam.hms.organization.domain.ServiceCategory;
import health.selam.hms.organization.domain.Tariff;
import health.selam.hms.organization.domain.TariffStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class OrganizationDtos {

    private OrganizationDtos() {}

    /** Codes are short, upper case and stable: they appear on printed tickets and in reports. */
    static final String CODE = "[A-Z0-9][A-Z0-9-]{0,39}";
    static final String CODE_MESSAGE = "Use 1 to 40 capital letters, digits or hyphens";

    // Organisation profile

    public record ProfileRequest(
            @NotBlank @Size(max = 200) String legalName,
            @NotBlank @Size(max = 160) String displayName,
            @NotBlank @Pattern(regexp = "[A-Z]{2}", message = "Two letter country code, for example ET") String countryCode,
            @NotBlank @Pattern(regexp = "[A-Z]{3}", message = "Three letter currency code, for example ETB") String defaultCurrency,
            @NotBlank @Size(max = 60) String timeZone,
            @Size(max = 60) String taxIdentifier,
            @Size(max = 40) String phone,
            @Email @Size(max = 160) String email,
            @Size(max = 400) String address) {}

    public record ProfileView(UUID organizationId, String legalName, String displayName, String countryCode,
                              String defaultCurrency, String timeZone, String taxIdentifier, String phone,
                              String email, String address, long version, Instant updatedAt) {

        public static ProfileView of(OrganizationProfile p) {
            return new ProfileView(p.getOrganizationId(), p.getLegalName(), p.getDisplayName(), p.getCountryCode(),
                    p.getDefaultCurrency(), p.getTimeZone(), p.getTaxIdentifier(), p.getPhone(), p.getEmail(),
                    p.getAddress(), p.getVersion(), p.getUpdatedAt());
        }
    }

    // Facilities

    public record CreateFacilityRequest(
            @NotBlank @Pattern(regexp = CODE, message = CODE_MESSAGE) String code,
            @NotBlank @Size(max = 160) String name,
            @NotNull FacilityType type,
            UUID parentId,
            @Size(max = 60) String timeZone,
            @Valid FacilityDetails details) {}

    public record FacilityDetails(
            @Size(max = 80) String region,
            @Size(max = 80) String city,
            @Size(max = 80) String subCity,
            @Size(max = 40) String woreda,
            @Size(max = 200) String addressLine,
            @Size(max = 40) String phone,
            @Email @Size(max = 160) String email,
            @Size(max = 80) String licenceNumber) {

        public static final FacilityDetails EMPTY = new FacilityDetails(null, null, null, null, null, null, null, null);
    }

    public record UpdateFacilityRequest(
            @NotBlank @Size(max = 160) String name,
            @NotBlank @Size(max = 60) String timeZone,
            @NotNull @Valid FacilityDetails details,
            long version) {}

    public record FacilityView(UUID id, UUID parentId, String code, String name, FacilityType type,
                               RecordStatus status, String timeZone, FacilityDetails details, long version) {

        public static FacilityView of(Facility f) {
            return new FacilityView(f.getId(), f.getParentId(), f.getCode(), f.getName(), f.getType(), f.getStatus(),
                    f.getTimeZone(), new FacilityDetails(f.getRegion(), f.getCity(), f.getSubCity(), f.getWoreda(),
                    f.getAddressLine(), f.getPhone(), f.getEmail(), f.getLicenceNumber()), f.getVersion());
        }
    }

    // Departments and locations

    public record CreateDepartmentRequest(
            @NotBlank @Pattern(regexp = CODE, message = CODE_MESSAGE) String code,
            @NotBlank @Size(max = 160) String name,
            @NotNull DepartmentType type) {}

    public record DepartmentView(UUID id, UUID facilityId, String code, String name, DepartmentType type,
                                 RecordStatus status, long version) {

        public static DepartmentView of(Department d) {
            return new DepartmentView(d.getId(), d.getFacilityId(), d.getCode(), d.getName(), d.getType(),
                    d.getStatus(), d.getVersion());
        }
    }

    public record CreateLocationRequest(
            @NotBlank @Pattern(regexp = CODE, message = CODE_MESSAGE) String code,
            @NotBlank @Size(max = 160) String name,
            @NotNull LocationType type,
            @Min(0) Integer capacity) {}

    public record LocationView(UUID id, UUID facilityId, UUID departmentId, String code, String name,
                               LocationType type, Integer capacity, RecordStatus status, long version) {

        public static LocationView of(Location l) {
            return new LocationView(l.getId(), l.getFacilityId(), l.getDepartmentId(), l.getCode(), l.getName(),
                    l.getType(), l.getCapacity(), l.getStatus(), l.getVersion());
        }
    }

    // Catalogue and tariffs

    public record CreateServiceRequest(
            @NotBlank @Pattern(regexp = CODE, message = CODE_MESSAGE) String code,
            @NotBlank @Size(max = 200) String name,
            @NotNull ServiceCategory category) {}

    public record ServiceView(UUID id, String code, String name, ServiceCategory category, RecordStatus status,
                              long version) {

        public static ServiceView of(BillableService s) {
            return new ServiceView(s.getId(), s.getCode(), s.getName(), s.getCategory(), s.getStatus(), s.getVersion());
        }
    }

    public record DraftTariffRequest(
            @NotNull UUID serviceId,
            UUID facilityId,
            @NotNull PayerCategory payerCategory,
            @NotNull @DecimalMin("0.00") @Digits(integer = 15, fraction = 2) BigDecimal amount,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
            @NotNull LocalDate effectiveFrom,
            LocalDate effectiveTo,
            @NotBlank @Size(max = 400) String reason) {}

    public record DecisionRequest(@Size(max = 400) String note) {}

    public record TariffView(UUID id, UUID serviceId, UUID facilityId, PayerCategory payerCategory,
                             BigDecimal amount, String currency, LocalDate effectiveFrom, LocalDate effectiveTo,
                             TariffStatus status, String reason, UUID createdBy, Instant createdAt,
                             UUID decidedBy, Instant decidedAt, String decisionNote) {

        public static TariffView of(Tariff t) {
            return new TariffView(t.getId(), t.getServiceId(), t.getFacilityId(), t.getPayerCategory(), t.getAmount(),
                    t.getCurrency(), t.getEffectiveFrom(), t.getEffectiveTo(), t.getStatus(), t.getReason(),
                    t.getCreatedBy(), t.getCreatedAt(), t.getDecidedBy(), t.getDecidedAt(), t.getDecisionNote());
        }
    }

    /** What billing charges for a service. Source says whether a facility price overrode the organisation's. */
    public record PriceView(UUID serviceId, String serviceCode, String serviceName, UUID facilityId,
                            PayerCategory payerCategory, LocalDate on, BigDecimal amount, String currency,
                            UUID tariffId, String source) {}
}
