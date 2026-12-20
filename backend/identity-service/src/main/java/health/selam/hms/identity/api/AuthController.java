package health.selam.hms.identity.api;

import health.selam.hms.common.api.ApiResponse;
import health.selam.hms.identity.api.dto.AuthDtos;
import health.selam.hms.identity.service.AuthenticationService;
import health.selam.hms.identity.service.MfaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication", description = "Sign-in, tokens, sessions, passwords and second factors")
public class AuthController {

    private final AuthenticationService auth;
    private final MfaService mfa;

    public AuthController(AuthenticationService auth, MfaService mfa) {
        this.auth = auth;
        this.mfa = mfa;
    }

    @PostMapping("/login")
    @Operation(summary = "Sign in. Returns MFA_REQUIRED when a code is needed, PASSWORD_CHANGE_REQUIRED on first use.")
    public ApiResponse<AuthDtos.TokenResponse> login(@Valid @RequestBody AuthDtos.LoginRequest request,
                                                     HttpServletRequest http) {
        return ApiResponse.ok(auth.login(request, client(http, request.deviceId())));
    }

    @PostMapping("/refresh")
    @Operation(summary = "Exchange a refresh token for a new pair. Each refresh token works once.")
    public ApiResponse<AuthDtos.TokenResponse> refresh(@Valid @RequestBody AuthDtos.RefreshRequest request) {
        return ApiResponse.ok(auth.refresh(request.refreshToken()));
    }

    @PostMapping("/password/expired")
    @Operation(summary = "Set a new password when sign-in was refused with PASSWORD_CHANGE_REQUIRED")
    public ApiResponse<Void> changeExpiredPassword(@Valid @RequestBody AuthDtos.ExpiredPasswordChangeRequest request,
                                                   HttpServletRequest http) {
        auth.changeExpiredPassword(request, client(http, null));
        return ApiResponse.ok(null, "Password changed. Sign in with the new password.");
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<AuthDtos.UserProfile> me(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(auth.profile(userId(jwt), organizationId(jwt), facilityId(jwt), sessionId(jwt)));
    }

    @PostMapping("/facility")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Work at another assigned facility. Returns new tokens; the old refresh token stops working.")
    public ApiResponse<AuthDtos.TokenResponse> switchFacility(@AuthenticationPrincipal Jwt jwt,
                                                              @Valid @RequestBody AuthDtos.SwitchFacilityRequest request) {
        return ApiResponse.ok(auth.switchFacility(userId(jwt), organizationId(jwt), sessionId(jwt), request.facilityId()),
                "Facility changed");
    }

    @PostMapping("/logout")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "End this session. Its refresh token stops working at once.")
    public ApiResponse<Void> logout(@AuthenticationPrincipal Jwt jwt) {
        auth.logout(userId(jwt), sessionId(jwt));
        return ApiResponse.ok(null, "Signed out");
    }

    @PostMapping("/password")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Change one's own password. Other sessions are signed out.")
    public ApiResponse<Void> changePassword(@AuthenticationPrincipal Jwt jwt,
                                            @Valid @RequestBody AuthDtos.ChangePasswordRequest request) {
        auth.changePassword(userId(jwt), organizationId(jwt), sessionId(jwt), request);
        return ApiResponse.ok(null, "Password changed");
    }

    @GetMapping("/sessions")
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<List<AuthDtos.SessionView>> sessions(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(auth.activeSessions(userId(jwt), sessionId(jwt)));
    }

    @DeleteMapping("/sessions/{sessionId}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Sign out one of one's own devices")
    public ApiResponse<Void> endSession(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID sessionId) {
        auth.endSession(userId(jwt), sessionId, "ENDED_BY_USER");
        return ApiResponse.ok(null, "Session ended");
    }

    @PostMapping("/mfa/totp")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Start authenticator set-up. Returns the secret and an otpauth URI for a QR code.")
    public ApiResponse<AuthDtos.TotpEnrollmentResponse> startTotp(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(mfa.startTotpEnrollment(userId(jwt), organizationId(jwt)));
    }

    @PostMapping("/mfa/totp/confirm")
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<Void> confirmTotp(@AuthenticationPrincipal Jwt jwt,
                                         @Valid @RequestBody AuthDtos.TotpCodeRequest request) {
        mfa.confirmTotp(userId(jwt), organizationId(jwt), sessionId(jwt), request.code());
        return ApiResponse.ok(null, "Authenticator confirmed. It will be asked for at every sign-in.");
    }

    @PostMapping("/mfa/totp/remove")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Void>> removeTotp(@AuthenticationPrincipal Jwt jwt,
                                                        @Valid @RequestBody AuthDtos.TotpCodeRequest request) {
        mfa.removeTotp(userId(jwt), organizationId(jwt), request.code());
        return ResponseEntity.ok(ApiResponse.ok(null, "Authenticator removed"));
    }

    static AuthenticationService.ClientInfo client(HttpServletRequest http, String deviceId) {
        return new AuthenticationService.ClientInfo(http.getRemoteAddr(), http.getHeader("User-Agent"), deviceId);
    }

    static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }

    static UUID organizationId(Jwt jwt) {
        return UUID.fromString(jwt.getClaimAsString("organization_id"));
    }

    static UUID sessionId(Jwt jwt) {
        return UUID.fromString(jwt.getClaimAsString("sid"));
    }

    static UUID facilityId(Jwt jwt) {
        String f = jwt.getClaimAsString("facility_id");
        return f == null ? null : UUID.fromString(f);
    }
}
