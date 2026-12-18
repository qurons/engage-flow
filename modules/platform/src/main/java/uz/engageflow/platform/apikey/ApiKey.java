package uz.engageflow.platform.apikey;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** API key metadata. The raw secret is never stored or returned after creation. */
public record ApiKey(UUID id, String name, String keyPrefix, List<String> scopes, Instant expiresAt,
                     Instant revokedAt, Instant lastUsedAt, Instant createdAt) {

    /** Result of creation: the only time the raw key is available. */
    public record Created(ApiKey key, String secret) {
    }
}
