package uz.engageflow.platform.webhook;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM encryption for webhook signing secrets at rest (security doc section 3). The key comes
 * from {@code engageflow.webhooks.encryption-key} (base64, 32 bytes) and should be provided by the
 * secret manager / KMS in deployed environments. Ciphertext layout: version(1) | iv(12) | ct+tag.
 */
@Component
public class SecretBox {

    private static final Logger log = LoggerFactory.getLogger(SecretBox.class);
    private static final byte VERSION = 1;
    private static final int IV_BYTES = 12;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public SecretBox(@Value("${engageflow.webhooks.encryption-key:}") String base64Key) {
        byte[] raw;
        if (base64Key == null || base64Key.isBlank()) {
            log.warn("engageflow.webhooks.encryption-key is not set; using an ephemeral key. Webhook secrets "
                    + "will not survive a restart. Set ENGAGEFLOW_WEBHOOK_ENCRYPTION_KEY outside local development.");
            raw = new byte[32];
            random.nextBytes(raw);
        } else {
            raw = Base64.getDecoder().decode(base64Key.strip());
            if (raw.length != 32) {
                throw new IllegalStateException("engageflow.webhooks.encryption-key must be 32 bytes (base64)");
            }
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    public byte[] seal(String plaintext) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(1 + IV_BYTES + ct.length).put(VERSION).put(iv).put(ct).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String open(byte[] sealed) {
        try {
            if (sealed.length < 1 + IV_BYTES || sealed[0] != VERSION) {
                throw new IllegalStateException("unknown secret envelope");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, sealed, 1, IV_BYTES));
            byte[] pt = cipher.doFinal(sealed, 1 + IV_BYTES, sealed.length - 1 - IV_BYTES);
            return new String(pt, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot decrypt webhook secret", e);
        }
    }

    /** Helper for operators: a fresh random key in the expected format. */
    public static String generateKey() {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        return Base64.getEncoder().encodeToString(raw);
    }
}
