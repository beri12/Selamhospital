package health.selam.hms.identity.api;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.common.api.PageResponse;
import health.selam.hms.identity.api.dto.AuthDtos;
import health.selam.hms.identity.api.dto.UserDtos;
import health.selam.hms.identity.service.UserAdministrationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Users and roles", description = "Account administration inside one organisation")
public class UserController {

    private final UserAdministrationService service;

    public UserController(UserAdministrationService service) {
        this.service = service;
    }

    @PostMapping("/users")
    @PreAuthorize("hasAuthority('PERM_user.manage')")
    @Operation(summary = "Create an account. The temporary password is returned once and must be changed at first sign-in.")
    public ResponseEntity<ApiResponse<UserDtos.CreatedUserResponse>> create(
            @Valid @RequestBody UserDtos.CreateUserRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(service.create(request), "User created"));
    }

    @GetMapping("/users")
    @PreAuthorize("hasAuthority('PERM_user.read')")
    public ApiResponse<PageResponse<UserDtos.UserView>> search(
            @RequestParam(required = false) String term,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "fullName") String sort) {
        Sort order = switch (sort) {
            case "username" -> Sort.by("username");
            case "lastLoginAt" -> Sort.by(Sort.Direction.DESC, "lastLoginAt");
            case "createdAt" -> Sort.by(Sort.Direction.DESC, "createdAt");
            default -> Sort.by("fullName");
        };
        return ApiResponse.ok(PageResponse.from(service.search(term,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), order))));
    }

    @GetMapping("/users/{userId}")
    @PreAuthorize("hasAuthority('PERM_user.read')")
    public ApiResponse<UserDtos.UserView> get(@PathVariable UUID userId) {
        return ApiResponse.ok(service.get(userId));
    }

    @PutMapping("/users/{userId}")
    @PreAuthorize("hasAuthority('PERM_user.manage')")
    public ApiResponse<UserDtos.UserView> update(@PathVariable UUID userId,
                                                 @Valid @RequestBody UserDtos.UpdateUserRequest request) {
        return ApiResponse.ok(service.update(userId, request), "User updated");
    }

    @PostMapping("/users/{userId}/suspend")
    @PreAuthorize("hasAuthority('PERM_user.manage')")
    @Operation(summary = "Suspend an account and end all its sessions")
    public ApiResponse<UserDtos.UserView> suspend(@PathVariable UUID userId,
                                                  @Valid @RequestBody UserDtos.ReasonRequest request) {
        return ApiResponse.ok(service.suspend(userId, request.reason()), "User suspended");
    }

    @PostMapping("/users/{userId}/activate")
    @PreAuthorize("hasAuthority('PERM_user.manage')")
    public ApiResponse<UserDtos.UserView> activate(@PathVariable UUID userId) {
        return ApiResponse.ok(service.activate(userId), "User activated");
    }

    @PostMapping("/users/{userId}/unlock")
    @PreAuthorize("hasAuthority('PERM_user.manage')")
    public ApiResponse<UserDtos.UserView> unlock(@PathVariable UUID userId) {
        return ApiResponse.ok(service.unlock(userId), "User unlocked");
    }

    @PostMapping("/users/{userId}/reset-password")
    @PreAuthorize("hasAuthority('PERM_user.manage')")
    @Operation(summary = "Issue a temporary password and end all sessions")
    public ApiResponse<UserDtos.CreatedUserResponse> resetPassword(@PathVariable UUID userId) {
        return ApiResponse.ok(service.resetPassword(userId), "Temporary password issued");
    }

    @PostMapping("/users/{userId}/reset-mfa")
    @PreAuthorize("hasAuthority('PERM_user.manage')")
    @Operation(summary = "Remove a lost authenticator so the user can set up a new one")
    public ApiResponse<Void> resetMfa(@PathVariable UUID userId) {
        service.resetMfa(userId);
        return ApiResponse.ok(null, "Authenticator removed");
    }

    @PutMapping("/users/{userId}/roles")
    @PreAuthorize("hasAuthority('PERM_user.manage')")
    public ApiResponse<UserDtos.UserView> replaceRoles(@PathVariable UUID userId,
                                                       @Valid @RequestBody UserDtos.ReplaceRolesRequest request) {
        return ApiResponse.ok(service.replaceRoles(userId, request.roles()), "Roles updated");
    }

    @PutMapping("/users/{userId}/facilities")
    @PreAuthorize("hasAuthority('PERM_user.manage')")
    public ApiResponse<UserDtos.UserView> replaceFacilities(@PathVariable UUID userId,
                                                            @Valid @RequestBody UserDtos.ReplaceFacilitiesRequest request) {
        return ApiResponse.ok(service.replaceFacilities(userId, request.facilityIds(), request.primaryFacilityId()),
                "Facilities updated");
    }

    @GetMapping("/users/{userId}/login-history")
    @PreAuthorize("hasAnyAuthority('PERM_user.manage', 'PERM_audit.read')")
    public ApiResponse<PageResponse<UserDtos.LoginAttemptView>> loginHistory(
            @PathVariable UUID userId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(PageResponse.from(service.loginHistory(userId,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200)))));
    }

    @GetMapping("/users/{userId}/sessions")
    @PreAuthorize("hasAuthority('PERM_user.manage')")
    public ApiResponse<List<AuthDtos.SessionView>> sessions(@PathVariable UUID userId) {
        return ApiResponse.ok(service.sessions(userId));
    }

    @DeleteMapping("/users/{userId}/sessions/{sessionId}")
    @PreAuthorize("hasAuthority('PERM_user.manage')")
    @Operation(summary = "Sign a user out of one device remotely")
    public ApiResponse<Void> endSession(@PathVariable UUID userId, @PathVariable UUID sessionId) {
        service.endSession(userId, sessionId);
        return ApiResponse.ok(null, "Session ended");
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAuthority('PERM_user.read')")
    public ApiResponse<List<UserDtos.RoleView>> roles() {
        return ApiResponse.ok(service.roles());
    }

    @GetMapping("/permissions")
    @PreAuthorize("hasAuthority('PERM_role.manage')")
    public ApiResponse<List<UserDtos.PermissionView>> permissions() {
        return ApiResponse.ok(service.permissionCatalogue());
    }

    @PutMapping("/roles/{roleCode}/permissions")
    @PreAuthorize("hasAuthority('PERM_role.manage')")
    public ApiResponse<UserDtos.RoleView> replacePermissions(@PathVariable String roleCode,
                                                             @Valid @RequestBody UserDtos.ReplacePermissionsRequest request) {
        return ApiResponse.ok(service.replaceRolePermissions(roleCode, Set.copyOf(request.permissions())),
                "Role updated");
    }
}
