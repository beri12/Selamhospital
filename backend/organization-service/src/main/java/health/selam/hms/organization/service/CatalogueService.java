package health.selam.hms.organization.service;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.organization.api.OrganizationDtos.CreateServiceRequest;
import health.selam.hms.organization.api.OrganizationDtos.DraftTariffRequest;
import health.selam.hms.organization.api.OrganizationDtos.PriceView;
import health.selam.hms.organization.api.OrganizationDtos.ServiceView;
import health.selam.hms.organization.api.OrganizationDtos.TariffView;
import health.selam.hms.organization.domain.BillableService;
import health.selam.hms.organization.domain.Facility;
import health.selam.hms.organization.domain.OrganizationProfile;
import health.selam.hms.organization.domain.PayerCategory;
import health.selam.hms.organization.domain.RecordStatus;
import health.selam.hms.organization.domain.ServiceCategory;
import health.selam.hms.organization.domain.Tariff;
import health.selam.hms.organization.domain.TariffRuleException;
import health.selam.hms.organization.domain.TariffStatus;
import health.selam.hms.organization.event.OrganizationEvents;
import health.selam.hms.organization.repository.OrganizationRepositories.BillableServiceRepository;
import health.selam.hms.organization.repository.OrganizationRepositories.ProfileRepository;
import health.selam.hms.organization.repository.OrganizationRepositories.TariffRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The catalogue of billable services and their prices.
 *
 * A price reaches billing only through an approved tariff, and a tariff is
 * approved by someone other than the person who drafted it. There is no other
 * path: no default price, no fallback amount.
 */
@Service
public class CatalogueService {

    /** How each tariff rule failure is reported. */
    private static final Map<String, HttpStatus> RULE_STATUS = Map.of(
            "SAME_PERSON", HttpStatus.FORBIDDEN,
            "TARIFF_OVERLAP", HttpStatus.CONFLICT,
            "TARIFF_ALREADY_DECIDED", HttpStatus.CONFLICT);

    private final BillableServiceRepository services;
    private final TariffRepository tariffs;
    private final ProfileRepository profiles;
    private final StructureService structure;
    private final OrganizationAccess access;
    private final OutboxRecorder outbox;

    public CatalogueService(BillableServiceRepository services, TariffRepository tariffs, ProfileRepository profiles,
                            StructureService structure, OrganizationAccess access, OutboxRecorder outbox) {
        this.services = services;
        this.tariffs = tariffs;
        this.profiles = profiles;
        this.structure = structure;
        this.access = access;
        this.outbox = outbox;
    }

    // Services

    @Transactional(readOnly = true)
    public List<ServiceView> services(ServiceCategory category) {
        UUID org = access.organizationId();
        List<BillableService> found = category == null
                ? services.findByOrganizationIdOrderByCode(org)
                : services.findByOrganizationIdAndCategoryOrderByCode(org, category);
        return found.stream().map(ServiceView::of).toList();
    }

    @Transactional
    @Audited(action = "CREATE", resourceType = "billable_service")
    public ServiceView createService(CreateServiceRequest request) {
        UUID org = access.organizationId();
        if (services.existsByOrganizationIdAndCode(org, request.code())) {
            throw new ConflictException("SERVICE_CODE_TAKEN", "Another service already uses code " + request.code() + ".");
        }
        BillableService service = new BillableService(UUID.randomUUID(), org, request.code(), request.name().trim(),
                request.category(), access.actor(), Instant.now());
        return ServiceView.of(services.saveAndFlush(service));
    }

    @Transactional
    @Audited(action = "STATUS_CHANGE", resourceType = "billable_service")
    public ServiceView setServiceStatus(UUID id, RecordStatus status) {
        BillableService service = findService(id);
        service.changeStatus(status, access.actor(), Instant.now());
        return ServiceView.of(services.saveAndFlush(service));
    }

    // Tariffs

    @Transactional(readOnly = true)
    public List<TariffView> tariffs(UUID serviceId, TariffStatus status) {
        UUID org = access.organizationId();
        List<Tariff> found;
        if (serviceId != null) {
            findService(serviceId);
            found = tariffs.findByOrganizationIdAndServiceIdOrderByEffectiveFromDesc(org, serviceId).stream()
                    .filter(t -> status == null || t.getStatus() == status).toList();
        } else if (status != null) {
            found = tariffs.findByOrganizationIdAndStatusOrderByCreatedAtDesc(org, status);
        } else {
            throw new DomainException("FILTER_REQUIRED", "Give a service or a status.", HttpStatus.BAD_REQUEST);
        }
        return found.stream().map(TariffView::of).toList();
    }

    @Transactional
    @Audited(action = "TARIFF_DRAFT", resourceType = "tariff")
    public TariffView draft(DraftTariffRequest request) {
        BillableService service = findService(request.serviceId());
        if (!service.isActive()) {
            throw new ConflictException("SERVICE_INACTIVE", service.getName() + " is inactive.");
        }
        Facility facility = facilityFor(request.facilityId());
        OrganizationProfile profile = requireProfile();
        StructureService.requireCurrency(request.currency());
        if (!request.currency().equals(profile.getDefaultCurrency())) {
            // Prices are held in the organisation's currency. Converting needs an approved
            // exchange rate, which this service does not hold, so it is refused, not guessed.
            throw new DomainException("CURRENCY_MISMATCH",
                    "Prices are set in " + profile.getDefaultCurrency() + ", the organisation's currency.",
                    HttpStatus.BAD_REQUEST);
        }
        LocalDate today = today(facility, profile);
        if (request.effectiveFrom().isBefore(today)) {
            throw new DomainException("BACKDATED_TARIFF",
                    "A tariff cannot start before today, " + today + ".", HttpStatus.BAD_REQUEST);
        }
        Tariff tariff = rules(() -> Tariff.draft(UUID.randomUUID(), access.organizationId(), service.getId(),
                facility == null ? null : facility.getId(), request.payerCategory(), request.amount(),
                request.currency(), request.effectiveFrom(), request.effectiveTo(), request.reason().trim(),
                access.actor(), Instant.now()));
        return TariffView.of(tariffs.saveAndFlush(tariff));
    }

    @Transactional
    @Audited(action = "TARIFF_APPROVE", resourceType = "tariff")
    public TariffView approve(UUID tariffId) {
        Tariff tariff = findTariff(tariffId);
        Facility facility = facilityFor(tariff.getFacilityId());
        // Lock the service so two approvals for it run one after the other.
        BillableService service = services.lockForPricing(tariff.getServiceId(), access.organizationId())
                .orElseThrow(() -> new NotFoundException("SERVICE_NOT_FOUND", "No such service."));
        List<Tariff> sameKey = tariff.getFacilityId() == null
                ? tariffs.findApprovedOrganizationWide(access.organizationId(), service.getId(), tariff.getPayerCategory())
                : tariffs.findApprovedForFacility(access.organizationId(), service.getId(), tariff.getPayerCategory(),
                        tariff.getFacilityId());
        Instant now = Instant.now();
        List<Tariff> closed = rules(() -> tariff.approve(access.actor(), today(facility, requireProfile()), sameKey, now));
        tariffs.saveAll(closed);
        tariffs.saveAndFlush(tariff);

        for (Tariff c : closed) {
            outbox.record(OrganizationEvents.TARIFF, c.getId(), "TariffClosed", 1,
                    new OrganizationEvents.TariffClosed(c.getId(), c.getOrganizationId(), tariff.getId(),
                            c.getEffectiveTo()));
        }
        outbox.record(OrganizationEvents.TARIFF, tariff.getId(), "TariffApproved", 1,
                new OrganizationEvents.TariffApproved(tariff.getId(), tariff.getOrganizationId(), service.getId(),
                        service.getCode(), service.getName(), tariff.getFacilityId(), tariff.getPayerCategory().name(),
                        tariff.getAmount(), tariff.getCurrency(), tariff.getEffectiveFrom(), tariff.getEffectiveTo()));
        return TariffView.of(tariff);
    }

    @Transactional
    @Audited(action = "TARIFF_REJECT", resourceType = "tariff")
    public TariffView reject(UUID tariffId, String note) {
        Tariff tariff = findTariff(tariffId);
        facilityFor(tariff.getFacilityId());
        rules(() -> {
            tariff.reject(access.actor(), note, Instant.now());
            return null;
        });
        return TariffView.of(tariffs.saveAndFlush(tariff));
    }

    /**
     * The price in force for a service on a day. A facility's own tariff wins over
     * the organisation's. No approved tariff means no price: billing must stop and
     * ask, never charge a guessed amount.
     */
    @Transactional(readOnly = true)
    public PriceView price(String serviceCode, UUID facilityId, PayerCategory payer, LocalDate on) {
        UUID org = access.organizationId();
        BillableService service = services.findByOrganizationIdAndCode(org, serviceCode)
                .orElseThrow(() -> new NotFoundException("SERVICE_NOT_FOUND", "No service with code " + serviceCode + "."));
        if (!service.isActive()) {
            throw new ConflictException("SERVICE_INACTIVE", service.getName() + " is inactive.");
        }
        Facility facility = facilityId == null ? null : structure.findFacility(facilityId);
        LocalDate day = on != null ? on : today(facility, profiles.findById(org).orElse(null));
        List<Tariff> applicable = facility == null
                ? tariffs.findApplicableOrganizationWide(org, service.getId(), payer, day)
                : tariffs.findApplicableAtFacility(org, service.getId(), payer, facility.getId(), day);
        Tariff chosen = applicable.stream()
                .min(Comparator.comparing((Tariff t) -> t.getFacilityId() == null))
                .orElseThrow(() -> new NotFoundException("TARIFF_NOT_FOUND",
                        "No approved price for " + service.getName() + " (" + payer + ") on " + day + "."));
        return new PriceView(service.getId(), service.getCode(), service.getName(), facilityId, payer, day,
                chosen.getAmount(), chosen.getCurrency(), chosen.getId(),
                chosen.getFacilityId() == null ? "ORGANIZATION" : "FACILITY");
    }

    // Helpers

    private BillableService findService(UUID id) {
        return services.findByIdAndOrganizationId(id, access.organizationId())
                .orElseThrow(() -> new NotFoundException("SERVICE_NOT_FOUND", "No such service."));
    }

    private Tariff findTariff(UUID id) {
        Tariff tariff = tariffs.findByIdAndOrganizationId(id, access.organizationId())
                .orElseThrow(() -> new NotFoundException("TARIFF_NOT_FOUND", "No such tariff."));
        if (tariff.getStatus() != TariffStatus.DRAFT) {
            throw new ConflictException("TARIFF_ALREADY_DECIDED",
                    "This tariff was already " + tariff.getStatus().name().toLowerCase() + ".");
        }
        return tariff;
    }

    /** A facility tariff is drafted and decided only by someone who can manage that facility. */
    private Facility facilityFor(UUID facilityId) {
        if (facilityId == null) {
            return null;
        }
        Facility facility = structure.findFacility(facilityId);
        access.requireManage(facility);
        return facility;
    }

    private OrganizationProfile requireProfile() {
        return profiles.findById(access.organizationId())
                .orElseThrow(() -> new ConflictException("PROFILE_NOT_SET_UP",
                        "Set up the organisation profile, including its currency, before pricing services."));
    }

    /** Today in the facility's time zone, or the organisation's. A tariff date is a local calendar day. */
    private static LocalDate today(Facility facility, OrganizationProfile profile) {
        String zone = facility != null ? facility.getTimeZone()
                : profile != null ? profile.getTimeZone() : "Africa/Addis_Ababa";
        return LocalDate.now(ZoneId.of(zone));
    }

    private static <T> T rules(java.util.function.Supplier<T> action) {
        try {
            return action.get();
        } catch (TariffRuleException e) {
            throw new DomainException(e.getCode(), e.getMessage(),
                    RULE_STATUS.getOrDefault(e.getCode(), HttpStatus.BAD_REQUEST));
        }
    }
}
