package health.selam.hms.organization.api;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.organization.api.OrganizationDtos.CreateDepartmentRequest;
import health.selam.hms.organization.api.OrganizationDtos.CreateFacilityRequest;
import health.selam.hms.organization.api.OrganizationDtos.CreateLocationRequest;
import health.selam.hms.organization.api.OrganizationDtos.DepartmentView;
import health.selam.hms.organization.api.OrganizationDtos.FacilityView;
import health.selam.hms.organization.api.OrganizationDtos.LocationView;
import health.selam.hms.organization.api.OrganizationDtos.ProfileRequest;
import health.selam.hms.organization.api.OrganizationDtos.ProfileView;
import health.selam.hms.organization.api.OrganizationDtos.UpdateFacilityRequest;
import health.selam.hms.organization.domain.RecordStatus;
import health.selam.hms.organization.service.StructureService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reading the structure is open to every signed-in member of the organisation:
 * staff need facility and room names on every screen. Changing it needs
 * facility.manage, and the service checks which facilities the caller covers.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Organisation", description = "Profile, facilities, departments, rooms and counters")
public class StructureController {

    private static final String MANAGE = "hasAuthority('PERM_facility.manage')";

    private final StructureService structure;

    public StructureController(StructureService structure) {
        this.structure = structure;
    }

    @GetMapping("/organization")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "The organisation's profile")
    public ApiResponse<ProfileView> profile() {
        return ApiResponse.ok(structure.profile());
    }

    @PutMapping("/organization")
    @PreAuthorize(MANAGE)
    @Operation(summary = "Set the organisation's profile. Organisation administrators only.")
    public ApiResponse<ProfileView> saveProfile(@Valid @RequestBody ProfileRequest request) {
        return ApiResponse.ok(structure.saveProfile(request), "Organisation profile saved");
    }

    @GetMapping("/facilities")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "The organisation's facilities")
    public ApiResponse<List<FacilityView>> facilities(@RequestParam(required = false) RecordStatus status) {
        return ApiResponse.ok(structure.facilities(status));
    }

    @GetMapping("/facilities/{facilityId}")
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<FacilityView> facility(@PathVariable UUID facilityId) {
        return ApiResponse.ok(structure.facility(facilityId));
    }

    @PostMapping("/facilities")
    @PreAuthorize(MANAGE)
    @Operation(summary = "Register a hospital, or a branch, clinic or centre under one")
    public ResponseEntity<ApiResponse<FacilityView>> createFacility(@Valid @RequestBody CreateFacilityRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(structure.createFacility(request), "Facility registered"));
    }

    @PutMapping("/facilities/{facilityId}")
    @PreAuthorize(MANAGE)
    @Operation(summary = "Change a facility's name, address and contact details")
    public ApiResponse<FacilityView> updateFacility(@PathVariable UUID facilityId,
                                                    @Valid @RequestBody UpdateFacilityRequest request) {
        return ApiResponse.ok(structure.updateFacility(facilityId, request), "Facility updated");
    }

    @PostMapping("/facilities/{facilityId}/deactivate")
    @PreAuthorize(MANAGE)
    public ApiResponse<FacilityView> deactivateFacility(@PathVariable UUID facilityId) {
        return ApiResponse.ok(structure.setFacilityStatus(facilityId, RecordStatus.INACTIVE), "Facility deactivated");
    }

    @PostMapping("/facilities/{facilityId}/activate")
    @PreAuthorize(MANAGE)
    public ApiResponse<FacilityView> activateFacility(@PathVariable UUID facilityId) {
        return ApiResponse.ok(structure.setFacilityStatus(facilityId, RecordStatus.ACTIVE), "Facility activated");
    }

    @GetMapping("/facilities/{facilityId}/departments")
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<List<DepartmentView>> departments(@PathVariable UUID facilityId) {
        return ApiResponse.ok(structure.departments(facilityId));
    }

    @PostMapping("/facilities/{facilityId}/departments")
    @PreAuthorize(MANAGE)
    public ResponseEntity<ApiResponse<DepartmentView>> createDepartment(
            @PathVariable UUID facilityId, @Valid @RequestBody CreateDepartmentRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(structure.createDepartment(facilityId, request), "Department created"));
    }

    @PostMapping("/departments/{departmentId}/deactivate")
    @PreAuthorize(MANAGE)
    public ApiResponse<DepartmentView> deactivateDepartment(@PathVariable UUID departmentId) {
        return ApiResponse.ok(structure.setDepartmentStatus(departmentId, RecordStatus.INACTIVE), "Department deactivated");
    }

    @PostMapping("/departments/{departmentId}/activate")
    @PreAuthorize(MANAGE)
    public ApiResponse<DepartmentView> activateDepartment(@PathVariable UUID departmentId) {
        return ApiResponse.ok(structure.setDepartmentStatus(departmentId, RecordStatus.ACTIVE), "Department activated");
    }

    @GetMapping("/facilities/{facilityId}/locations")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Rooms, counters, bays and wards of a facility")
    public ApiResponse<List<LocationView>> locations(@PathVariable UUID facilityId) {
        return ApiResponse.ok(structure.locations(facilityId));
    }

    @PostMapping("/departments/{departmentId}/locations")
    @PreAuthorize(MANAGE)
    public ResponseEntity<ApiResponse<LocationView>> createLocation(
            @PathVariable UUID departmentId, @Valid @RequestBody CreateLocationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(structure.createLocation(departmentId, request), "Room or counter created"));
    }

    @PostMapping("/locations/{locationId}/deactivate")
    @PreAuthorize(MANAGE)
    public ApiResponse<LocationView> deactivateLocation(@PathVariable UUID locationId) {
        return ApiResponse.ok(structure.setLocationStatus(locationId, RecordStatus.INACTIVE), "Room or counter deactivated");
    }

    @PostMapping("/locations/{locationId}/activate")
    @PreAuthorize(MANAGE)
    public ApiResponse<LocationView> activateLocation(@PathVariable UUID locationId) {
        return ApiResponse.ok(structure.setLocationStatus(locationId, RecordStatus.ACTIVE), "Room or counter activated");
    }
}
