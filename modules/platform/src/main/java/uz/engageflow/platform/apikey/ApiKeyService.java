package uz.engageflow.platform.apikey;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Array;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.kernel.TenantId;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.audit.AuditService;
import uz.engageflow.platform.support.Times;
import uz.engageflow.platform.support.Validation;

/**
 * Scoped API keys (FR-005, FR-062). Keys look like {@code ef_live_<43 chars>}; only a SHA-256
 * hash is stored. Revocation is checked on every request (no cache), so it is immediate.
 */
@Service
public class ApiKeyService {

    public static final String KEY_PREFIX = "ef_live_";
    private static final int DISPLAY_PREFIX_LENGTH = KEY_PREFIX.length() + 6;
    private static final Duration LAST_USED_GRANULARITY = Duration.ofMinutes(1);

    private static final RowMapper<ApiKey> MAPPER = (rs, n) -> new ApiKey(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("key_prefix"),
            scopes(rs.getArray("scopes")), Times.instant(rs, "expires_at"), Times.instant(rs, "revoked_at"),
            Times.instant(rs, "last_used_at"), Times.instant(rs, "created_at"));

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final AuditService audit;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public ApiKeyService(JdbcClient jdbc, PublicIds ids, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public ApiKey.Created create(TenantPrincipal principal, String name, List<String> scopes, Instant expiresAt) {
        principal.require(Permission.API_KEYS_MANAGE);
        if (name == null || name.isBlank() || name.length() > 100) {
            throw Validation.invalid("name", "invalid_length");
        }
        if (scopes == null || scopes.isEmpty()) {
            throw Validation.invalid("scopes", "required");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String scope : scopes) {
            Permission p = Permission.fromScope(scope).orElseThrow(() -> Validation.invalid("scopes", "unknown_scope"));
            // A key can never hold more than the person who creates it.
            if (!principal.has(p)) {
                throw Validation.invalid("scopes", "exceeds_creator_permissions");
            }
            normalized.add(scope);
        }
        if (expiresAt != null && !expiresAt.isAfter(clock.instant())) {
            throw Validation.invalid("expires_at", "must_be_in_future");
        }

        byte[] secretBytes = new byte[32];
        random.nextBytes(secretBytes);
        String secret = KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
        UUID id = ids.newUuid();
        jdbc.sql("""
                INSERT INTO api_keys (id, tenant_id, name, key_prefix, key_hash, scopes, created_by, expires_at, created_at)
                VALUES (:id, :t, :name, :prefix, :hash, :scopes, :createdBy, :expiresAt, :now)
                """)
                .param("id", id)
                .param("t", principal.tenant())
                .param("name", name.trim())
                .param("prefix", secret.substring(0, DISPLAY_PREFIX_LENGTH))
                .param("hash", hash(secret))
                .param("scopes", normalized.toArray(String[]::new))
                .param("createdBy", principal.actorType() == uz.engageflow.platform.access.ActorType.USER ? principal.actorId() : null)
                .param("expiresAt", Times.utc(expiresAt))
                .param("now", Times.utc(clock.instant()))
                .update();
        audit.record(principal, "api_key.created", "api_key", id, Map.of("scopes", List.copyOf(normalized)));
        return new ApiKey.Created(get(principal, id), secret);
    }

    public List<ApiKey> list(TenantPrincipal principal) {
        principal.require(Permission.API_KEYS_MANAGE);
        return jdbc.sql("SELECT * FROM api_keys WHERE tenant_id = :t ORDER BY created_at DESC")
                .param("t", principal.tenant()).query(MAPPER).list();
    }

    public ApiKey get(TenantPrincipal principal, UUID id) {
        principal.require(Permission.API_KEYS_MANAGE);
        return jdbc.sql("SELECT * FROM api_keys WHERE id = :id AND tenant_id = :t")
                .param("id", id).param("t", principal.tenant()).query(MAPPER).optional()
                .orElseThrow(() -> ApplicationException.notFound("API key"));
    }

    @Transactional
    public ApiKey revoke(TenantPrincipal principal, UUID id) {
        ApiKey key = get(principal, id);
        if (key.revokedAt() == null) {
            jdbc.sql("UPDATE api_keys SET revoked_at = :now WHERE id = :id AND tenant_id = :t AND revoked_at IS NULL")
                    .param("now", Times.utc(clock.instant())).param("id", id).param("t", principal.tenant()).update();
            audit.record(principal, "api_key.revoked", "api_key", id, Map.of());
        }
        return get(principal, id);
    }

    /** Authenticates a raw key. Empty for unknown, revoked or expired keys, or a suspended tenant. */
    @Transactional
    public Optional<TenantPrincipal> authenticate(String secret) {
        if (secret == null || !secret.startsWith(KEY_PREFIX) || secret.length() > 128) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        record Row(UUID id, UUID tenantId, List<String> scopes, Instant lastUsedAt) {
        }
        Optional<Row> row = jdbc.sql("""
                SELECT k.id, k.tenant_id, k.scopes, k.last_used_at FROM api_keys k
                JOIN organizations o ON o.id = k.tenant_id
                WHERE k.key_hash = :hash AND k.revoked_at IS NULL
                  AND (k.expires_at IS NULL OR k.expires_at > :now) AND o.status = 'active'
                """)
                .param("hash", hash(secret)).param("now", Times.utc(now))
                .query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                        scopes(rs.getArray("scopes")), Times.instant(rs, "last_used_at")))
                .optional();
        return row.map(r -> {
            if (r.lastUsedAt() == null || r.lastUsedAt().plus(LAST_USED_GRANULARITY).isBefore(now)) {
                jdbc.sql("UPDATE api_keys SET last_used_at = :now WHERE id = :id")
                        .param("now", Times.utc(now)).param("id", r.id()).update();
            }
            Set<Permission> permissions = EnumSet.noneOf(Permission.class);
            r.scopes().forEach(s -> Permission.fromScope(s).ifPresent(permissions::add));
            return TenantPrincipal.apiKey(new TenantId(r.tenantId()), r.id(), permissions);
        });
    }

    static byte[] hash(String secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> scopes(Array array) throws java.sql.SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
