import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Makes the two keys identity needs, once, for a local machine whose database is kept between runs:
 * an RSA signing key in PKCS#8 PEM (tokens) and 32 random bytes in base64 (MFA secrets at rest).
 * Throwaway keys do not suit a kept database: MFA secrets encrypted under one start's key cannot be read
 * after the next start. Existing files are never replaced.
 *
 *   java scripts/local/GenerateLocalKeys.java .local/keys
 *
 * Local use only. Production keys come from a secret store, never from this file.
 */
public class GenerateLocalKeys {
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args.length > 0 ? args[0] : ".local/keys");
        Files.createDirectories(dir);

        Path signing = dir.resolve("signing-key.pem");
        if (Files.notExists(signing)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                    .encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
            Files.writeString(signing, "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n");
            System.out.println("wrote " + signing);
        }

        Path data = dir.resolve("data-key.txt");
        if (Files.notExists(data)) {
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            Files.writeString(data, Base64.getEncoder().encodeToString(key) + "\n");
            System.out.println("wrote " + data);
        }
    }
}
