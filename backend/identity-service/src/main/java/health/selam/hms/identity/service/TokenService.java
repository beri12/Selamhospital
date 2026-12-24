package health.selam.hms.identity.service;

import com.nimbusds.jose.jwk.RSAKey;
import health.selam.hms.identity.config.IdentityProperties;
import health.selam.hms.identity.domain.AccessSession;
import health.selam.hms.identity.domain.RefreshToken;
import health.selam.hms.identity.domain.UserAccount;
import health.selam.hms.identity.repository.IdentityRepositories.RefreshTokenRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Issues the two tokens. The access token is a short lived signed JWT that
 * every service can verify on its own. The refresh token is an opaque random
 * value, only its hash is stored, and it is good for one use.
 */
@Service
public class TokenService {

    public record IssuedTokens(String accessToken, Instant accessTokenExpiresAt,
                               String refreshToken, Instant refreshTokenExpiresAt) {}

    private final JwtEncoder encoder;
    private final RSAKey signingKey;
    private final IdentityProperties props;
    private final RefreshTokenRepository refreshTokens;
    private final SecureRandom random = new SecureRandom();

    public TokenService(JwtEncoder encoder, RSAKey signingKey, IdentityProperties props,
                        RefreshTokenRepository refreshTokens) {
        this.encoder = encoder;
        this.signingKey = signingKey;
        this.props = props;
        this.refreshTokens = refreshTokens;
    }

    /**
     * @param allowedFacilities the facilities the user can work at now: those
     *                          assigned, less any known to be closed
     * @param enrolmentOnly     the user must set up an authenticator first: the
     *                          token carries no roles or permissions, and every
     *                          service refuses it outside the enrolment paths
     */
    public IssuedTokens issue(UserAccount user, AccessSession session, Set<UUID> allowedFacilities,
                              boolean enrolmentOnly, Instant now) {
        Instant accessExpiry = now.plus(props.accessTokenTtl());
        List<String> amr = new ArrayList<>(List.of("pwd"));
        if (session.isMfaVerified()) {
            amr.add("otp");
        }
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(props.issuer())
                .subject(user.getId().toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .notBefore(now)
                .expiresAt(accessExpiry)
                .claim("sid", session.getId().toString())
                .claim("organization_id", user.getOrganizationId().toString())
                .claim("allowed_facilities", allowedFacilities.stream().map(UUID::toString).toList())
                .claim("roles", enrolmentOnly ? List.of() : List.copyOf(user.roleCodes()))
                .claim("permissions", enrolmentOnly ? List.of() : List.copyOf(user.permissionCodes()))
                .claim("name", user.getFullName())
                .claim("preferred_username", user.getUsername())
                .claim("amr", amr);
        if (enrolmentOnly) {
            claims.claim("mfa_enrolment_only", true);
        }
        if (session.getFacilityId() != null) {
            claims.claim("facility_id", session.getFacilityId().toString());
        }
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(signingKey.getKeyID()).build();
        String accessToken = encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();

        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String refreshValue = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Instant refreshExpiry = now.plus(props.refreshTokenTtl());
        refreshTokens.save(new RefreshToken(UUID.randomUUID(), session.getId(), user.getId(),
                hash(refreshValue), now, refreshExpiry));

        return new IssuedTokens(accessToken, accessExpiry, refreshValue, refreshExpiry);
    }

    public static String hash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
