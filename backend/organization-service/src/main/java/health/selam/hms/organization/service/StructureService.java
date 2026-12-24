package health.selam.hms.organization.service;

import health.selam.hms.common.audit.Audited;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.error.DomainException;
import health.selam.hms.common.error.NotFoundException;
import health.selam.hms.common.outbox.OutboxRecorder;
import health.selam.hms.organization.api.OrganizationDtos.CreateDepartmentRequest;
import health.selam.hms.organization.api.OrganizationDtos.CreateFacilityRequest;
import health.selam.hms.organization.api.OrganizationDtos.CreateLocationRequest;
import health.selam.hms.organization.api.OrganizationDtos.DepartmentView;
import health.selam.hms.organization.api.OrganizationDtos.FacilityDetails;
import health.selam.hms.organization.api.OrganizationDtos.FacilityView;
import health.selam.hms.organization.api.OrganizationDtos.LocationView;
import health.selam.hms.organization.api.OrganizationDtos.ProfileRequest;
import health.selam.hms.organization.api.OrganizationDtos.ProfileView;
import health.selam.hms.organization.api.OrganizationDtos.UpdateFacilityRequest;
import health.selam.hms.organization.domain.Department;
import health.selam.hms.organization.domain.Facility;
import health.selam.hms.organization.domain.FacilityType;
import health.selam.hms.organization.domain.Location;
import health.selam.hms.organization.domain.OrganizationProfile;
import health.selam.hms.organization.domain.RecordStatus;
import health.selam.hms.organization.event.OrganizationEvents;
import health.selam.hms.organization.repository.OrganizationRepositories.DepartmentRepository;
import health.selam.hms.organization.repository.OrganizationRepositories.FacilityRepository;
import health.selam.hms.organization.repository.OrganizationRepositories.LocationRepository;
import health.selam.hms.organization.repository.OrganizationRepositories.ProfileRepository;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The organisation's profile and its tree of facilities, departments and locations. */
@Service
public class StructureService {

    private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());

    private final ProfileRepository profiles;
    private final FacilityRepository facilities;
    private final DepartmentRepository departments;
    private final LocationRepository locations;
    private final OrganizationAccess access;
    private final OutboxRecorder outbox;
    private final String defaultTimeZone;

    public StructureService(ProfileRepository profiles, FacilityRepository facilities,
                            DepartmentRepository departments, LocationRepository locations,
                            OrganizationAccess access, OutboxRecorder outbox,
                            @Value("${selam.organization.default-time-zone:Africa/Addis_Ababa}") String defaultTimeZone) {
        this.profiles = profiles;
        this.facilities = facilities;
        this.departments = departments;
        this.locations = locations;
        this.access = access;
        this.outbox = outbox;
        this.defaultTimeZone = defaultTimeZone;
    }

    // Profile

    @Transactional(readOnly = true)
    public ProfileView profile() {
        return profiles.findById(access.organizationId()).map(ProfileView::of)
                .orElseThrow(() -> new NotFoundException("PROFILE_NOT_SET_UP",
                        "The organisation profile has not been set up yet."));
    }

    @Transactional
    @Audited(action = "UPDATE", resourceType = "organization_profile")
    public ProfileView saveProfile(ProfileRequest request) {
        access.requireOrganizationWide("change the organisation profile");
        if (!COUNTRIES.contains(request.countryCode())) {
            throw invalid("UNKNOWN_COUNTRY", "That is not an ISO 3166 country code.");
        }
        requireCurrency(request.defaultCurrency());
        requireZone(request.timeZone());
        UUID org = access.organizationId();
        OrganizationProfile profile = profiles.findById(org).orElseGet(() -> new OrganizationProfile(org));
        profile.update(request.legalName().trim(), request.displayName().trim(), request.countryCode(),
                request.defaultCurrency(), request.timeZone(), blankToNull(request.taxIdentifier()),
                blankToNull(request.phone()), blankToNull(request.email()), blankToNull(request.address()),
                access.actor(), Instant.now());
        return ProfileView.of(profiles.saveAndFlush(profile));
    }

    // Facilities

    @Transactional(readOnly = true)
    public List<FacilityView> facilities(RecordStatus status) {
        UUID org = access.organizationId();
        List<Facility> found = status == null
                ? facilities.findByOrganizationIdOrderByName(org)
                : facilities.findByOrganizationIdAndStatusOrderByName(org, status);
        return found.stream().map(FacilityView::of).toList();
    }

    @Transactional(readOnly = true)
    public FacilityView facility(UUID id) {
        return FacilityView.of(findFacility(id));
    }

    @Transactional
    @Audited(action = "CREATE", resourceType = "facility")
    public FacilityView createFacility(CreateFacilityRequest request) {
        UUID org = access.organizationId();
        Facility parent = null;
        if (request.type() == FacilityType.HOSPITAL) {
            if (request.parentId() != null) {
                throw invalid("HOSPITAL_HAS_NO_PARENT", "A hospital is the top of its tree and has no parent.");
            }
            access.requireOrganizationWide("register a hospital");
        } else if (request.parentId() != null) {
            parent = findFacility(request.parentId());
            if (parent.getType() != FacilityType.HOSPITAL) {
                throw invalid("PARENT_NOT_HOSPITAL", "A facility can only sit under a hospital.");
            }
            if (!parent.isActive()) {
                throw new ConflictException("PARENT_INACTIVE", parent.getName() + " is inactive.");
            }
            access.requireManage(parent);
        } else {
            access.requireOrganizationWide("register a facility outside a hospital");
        }
        if (facilities.existsByOrganizationIdAndCode(org, request.code())) {
            throw new ConflictException("FACILITY_CODE_TAKEN", "Another facility already uses code " + request.code() + ".");
        }
        String zone = request.timeZone() == null || request.timeZone().isBlank()
                ? (parent != null ? parent.getTimeZone() : defaultTimeZone)
                : requireZone(request.timeZone());

        Instant now = Instant.now();
        Facility facility = new Facility(UUID.randomUUID(), org, parent == null ? null : parent.getId(),
                request.code(), request.name().trim(), request.type(), zone, access.actor(), now);
        FacilityDetails d = request.details() == null ? FacilityDetails.EMPTY : request.details();
        facility.describe(facility.getName(), d.region(), d.city(), d.subCity(), d.woreda(), d.addressLine(),
                d.phone(), d.email(), d.licenceNumber(), zone, access.actor(), now);
        facilities.saveAndFlush(facility);
        outbox.record(OrganizationEvents.FACILITY, facility.getId(), "FacilityRegistered", 1,
                new OrganizationEvents.FacilityRegistered(facility.getId(), org, facility.getParentId(),
                        facility.getCode(), facility.getName(), facility.getType().name(), facility.getTimeZone()));
        return FacilityView.of(facility);
    }

    @Transactional
    @Audited(action = "UPDATE", resourceType = "facility")
    public FacilityView updateFacility(UUID id, UpdateFacilityRequest request) {
        Facility facility = findFacility(id);
        access.requireManage(facility);
        requireVersion(facility.getVersion(), request.version());
        FacilityDetails d = request.details();
        facility.describe(request.name().trim(), d.region(), d.city(), d.subCity(), d.woreda(), d.addressLine(),
                d.phone(), d.email(), d.licenceNumber(), requireZone(request.timeZone()), access.actor(), Instant.now());
        facilities.saveAndFlush(facility);
        recordChange(facility);
        return FacilityView.of(facility);
    }

    @Transactional
    @Audited(action = "STATUS_CHANGE", resourceType = "facility")
    public FacilityView setFacilityStatus(UUID id, RecordStatus status) {
        Facility facility = findFacility(id);
        access.requireManage(facility);
        if (facility.getStatus() == status) {
            return FacilityView.of(facility);
        }
        if (status == RecordStatus.INACTIVE) {
            if (facilities.existsByParentIdAndStatus(id, RecordStatus.ACTIVE)) {
                throw new ConflictException("ACTIVE_CHILDREN",
                        "Deactivate the branches under " + facility.getName() + " first.");
            }
            if (departments.existsByFacilityIdAndStatus(id, RecordStatus.ACTIVE)) {
                throw new ConflictException("ACTIVE_DEPARTMENTS",
                        "Deactivate the departments of " + facility.getName() + " first.");
            }
        } else if (facility.getParentId() != null && !findFacility(facility.getParentId()).isActive()) {
            throw new ConflictException("PARENT_INACTIVE", "Reactivate the hospital this facility sits under first.");
        }
        facility.changeStatus(status, access.actor(), Instant.now());
        facilities.saveAndFlush(facility);
        recordChange(facility);
        return FacilityView.of(facility);
    }

    // Departments

    @Transactional(readOnly = true)
    public List<DepartmentView> departments(UUID facilityId) {
        findFacility(facilityId);
        return departments.findByFacilityIdAndOrganizationIdOrderByName(facilityId, access.organizationId())
                .stream().map(DepartmentView::of).toList();
    }

    @Transactional
    @Audited(action = "CREATE", resourceType = "department")
    public DepartmentView createDepartment(UUID facilityId, CreateDepartmentRequest request) {
        Facility facility = findFacility(facilityId);
        access.requireManage(facility);
        requireActive(facility);
        if (departments.existsByFacilityIdAndCode(facilityId, request.code())) {
            throw new ConflictException("DEPARTMENT_CODE_TAKEN",
                    facility.getName() + " already has a department with code " + request.code() + ".");
        }
        Department department = new Department(UUID.randomUUID(), access.organizationId(), facilityId,
                request.code(), request.name().trim(), request.type(), access.actor(), Instant.now());
        departments.saveAndFlush(department);
        recordChange(department);
        return DepartmentView.of(department);
    }

    @Transactional
    @Audited(action = "STATUS_CHANGE", resourceType = "department")
    public DepartmentView setDepartmentStatus(UUID id, RecordStatus status) {
        Department department = departments.findByIdAndOrganizationId(id, access.organizationId())
                .orElseThrow(() -> new NotFoundException("DEPARTMENT_NOT_FOUND", "No such department."));
        Facility facility = findFacility(department.getFacilityId());
        access.requireManage(facility);
        if (status == RecordStatus.INACTIVE
                && locations.existsByDepartmentIdAndStatus(id, RecordStatus.ACTIVE)) {
            throw new ConflictException("ACTIVE_LOCATIONS", "Deactivate the rooms of " + department.getName() + " first.");
        }
        if (status == RecordStatus.ACTIVE) {
            requireActive(facility);
        }
        department.changeStatus(status, access.actor(), Instant.now());
        departments.saveAndFlush(department);
        recordChange(department);
        return DepartmentView.of(department);
    }

    // Locations

    @Transactional(readOnly = true)
    public List<LocationView> locations(UUID facilityId) {
        findFacility(facilityId);
        return locations.findByFacilityIdAndOrganizationIdOrderByName(facilityId, access.organizationId())
                .stream().map(LocationView::of).toList();
    }

    @Transactional
    @Audited(action = "CREATE", resourceType = "location")
    public LocationView createLocation(UUID departmentId, CreateLocationRequest request) {
        Department department = departments.findByIdAndOrganizationId(departmentId, access.organizationId())
                .orElseThrow(() -> new NotFoundException("DEPARTMENT_NOT_FOUND", "No such department."));
        Facility facility = findFacility(department.getFacilityId());
        access.requireManage(facility);
        if (!department.isActive()) {
            throw new ConflictException("DEPARTMENT_INACTIVE", department.getName() + " is inactive.");
        }
        if (locations.existsByFacilityIdAndCode(facility.getId(), request.code())) {
            throw new ConflictException("LOCATION_CODE_TAKEN",
                    facility.getName() + " already has a room or counter with code " + request.code() + ".");
        }
        Location location = new Location(UUID.randomUUID(), access.organizationId(), facility.getId(), departmentId,
                request.code(), request.name().trim(), request.type(), request.capacity(), access.actor(), Instant.now());
        return LocationView.of(locations.saveAndFlush(location));
    }

    @Transactional
    @Audited(action = "STATUS_CHANGE", resourceType = "location")
    public LocationView setLocationStatus(UUID id, RecordStatus status) {
        Location location = locations.findByIdAndOrganizationId(id, access.organizationId())
                .orElseThrow(() -> new NotFoundException("LOCATION_NOT_FOUND", "No such room or counter."));
        access.requireManage(findFacility(location.getFacilityId()));
        location.changeStatus(status, access.actor(), Instant.now());
        return LocationView.of(locations.saveAndFlush(location));
    }

    // Helpers

    /** A facility of another organisation reads as not found, never as forbidden. */
    Facility findFacility(UUID id) {
        return facilities.findByIdAndOrganizationId(id, access.organizationId())
                .orElseThrow(() -> new NotFoundException("FACILITY_NOT_FOUND", "No such facility."));
    }

    private void recordChange(Facility f) {
        outbox.record(OrganizationEvents.FACILITY, f.getId(), "FacilityChanged",
                OrganizationEvents.FACILITY_CHANGED_VERSION,
                new OrganizationEvents.FacilityChanged(f.getId(), f.getOrganizationId(), f.getParentId(),
                        f.getCode(), f.getName(), f.getType().name(), f.getStatus().name(), f.getTimeZone()));
    }

    private void recordChange(Department d) {
        outbox.record(OrganizationEvents.DEPARTMENT, d.getId(), "DepartmentChanged", 1,
                new OrganizationEvents.DepartmentChanged(d.getId(), d.getOrganizationId(), d.getFacilityId(),
                        d.getCode(), d.getName(), d.getType().name(), d.getStatus().name()));
    }

    private static void requireActive(Facility facility) {
        if (!facility.isActive()) {
            throw new ConflictException("FACILITY_INACTIVE", facility.getName() + " is inactive.");
        }
    }

    /** The version the client last read. A stale edit is refused rather than silently overwriting. */
    private static void requireVersion(long current, long expected) {
        if (current != expected) {
            throw new ObjectOptimisticLockingFailureException(Facility.class, "stale version");
        }
    }

    static String requireZone(String zone) {
        try {
            return ZoneId.of(zone).getId();
        } catch (DateTimeException e) {
            throw invalid("UNKNOWN_TIME_ZONE", "That is not a time zone, for example Africa/Addis_Ababa.");
        }
    }

    static void requireCurrency(String code) {
        try {
            Currency.getInstance(code);
        } catch (IllegalArgumentException e) {
            throw invalid("UNKNOWN_CURRENCY", "That is not an ISO 4217 currency code.");
        }
    }

    static DomainException invalid(String code, String message) {
        return new DomainException(code, message, HttpStatus.BAD_REQUEST);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
