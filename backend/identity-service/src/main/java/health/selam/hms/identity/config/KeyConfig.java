package health.selam.hms.identity.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import health.selam.hms.identity.security.SecretCipher;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Signing and encryption keys. The private signing key never leaves this
 * service; other services verify tokens with the public half, published at
 * {@code /.well-known/jwks.json}.
 */
@Configuration
@EnableConfigurationProperties(IdentityProperties.class)
public class KeyConfig {

    private static final Logger log = LoggerFactory.getLogger(KeyConfig.class);

    @Bean
    public RSAKey signingKey(IdentityProperties props) throws Exception {
        IdentityProperties.Keys keys = props.keys();
        KeyPair pair;
        if (keys.signingKeyPem() != null && !keys.signingKeyPem().isBlank()) {
            pair = fromPem(keys.signingKeyPem());
        } else if (keys.allowEphemeral()) {
            log.warn("No signing key configured. Generating a throwaway key: tokens will not survive a restart. "
                    + "Never run like this outside development.");
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            pair = generator.generateKeyPair();
        } else {
            throw new IllegalStateException("selam.identity.keys.signing-key-pem is not set. Provide an RSA private "
                    + "key (PKCS#8 PEM) from the secret store.");
        }
        RSAPublicKey publicKey = (RSAPublicKey) pair.getPublic();
        if (publicKey.getModulus().bitLength() < 2048) {
            throw new IllegalStateException("The signing key must be at least 2048 bits.");
        }
        return new RSAKey.Builder(publicKey).privateKey(pair.getPrivate()).keyID(keys.signingKeyId()).build();
    }

    @Bean
    public JwtEncoder jwtEncoder(RSAKey signingKey) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(signingKey)));
    }

    /** The identity service checks its own tokens locally rather than fetching its own key set over HTTP. */
    @Bean
    public JwtDecoder jwtDecoder(RSAKey signingKey, IdentityProperties props) throws Exception {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(signingKey.toRSAPublicKey()).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(props.issuer())));
        return decoder;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    public SecretCipher secretCipher(IdentityProperties props) {
        String dataKey = props.keys().dataKey();
        if (dataKey != null && !dataKey.isBlank()) {
            return new SecretCipher(Base64.getDecoder().decode(dataKey.trim()));
        }
        if (props.keys().allowEphemeral()) {
            log.warn("No data key configured. MFA enrolments will not survive a restart.");
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            return new SecretCipher(key);
        }
        throw new IllegalStateException("selam.identity.keys.data-key is not set. Provide 32 random bytes, base64.");
    }

    static KeyPair fromPem(String pem) throws Exception {
        String body = pem.replaceAll("-----BEGIN [A-Z ]+-----", "")
                .replaceAll("-----END [A-Z ]+-----", "")
                .replaceAll("\\s", "");
        if (pem.contains("BEGIN RSA PRIVATE KEY")) {
            throw new IllegalStateException("The signing key is PKCS#1. Convert it with "
                    + "'openssl pkcs8 -topk8 -nocrypt' and provide the PKCS#8 form.");
        }
        KeyFactory factory = KeyFactory.getInstance("RSA");
        RSAPrivateCrtKey privateKey = (RSAPrivateCrtKey) factory.generatePrivate(
                new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
        RSAPublicKey publicKey = (RSAPublicKey) factory.generatePublic(
                new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
        return new KeyPair(publicKey, privateKey);
    }
}
