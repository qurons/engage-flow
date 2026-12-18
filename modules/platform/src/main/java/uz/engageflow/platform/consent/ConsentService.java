package uz.engageflow.platform.consent;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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
 * Consent history and suppression (FR-013..015). Consent rows are append-only; the current state
 * is the latest record per (customer, channel, purpose). {@link #evaluate} is the single policy
 * entry point that dispatch must call immediately before sending (ADR-005).
 */
@Service
public class ConsentService {

    private static final Duration MAX_FUTURE_SKEW = Duration.ofMinutes(5);

    private static final RowMapper<ConsentRecord> MAPPER = (rs, n) -> new ConsentRecord(
            rs.getObject("id", UUID.class), rs.getObject("customer_id", UUID.class),
            Channel.valueOf(rs.getString("channel").toUpperCase(Locale.ROOT)),
            MessagePurpose.valueOf(rs.getString("purpose").toUpperCase(Locale.ROOT)),
            ConsentRecord.Status.valueOf(rs.getString("status").toUpperCase(Locale.ROOT)),
            rs.getString("source"), rs.getString("evidence_ref"),
            Times.instant(rs, "recorded_at"), Times.instant(rs, "created_at"));

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final AuditService audit;
    private final Clock clock;

    public ConsentService(JdbcClient jdbc, PublicIds ids, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public ConsentRecord record(TenantPrincipal principal, UUID customerId, Channel channel, MessagePurpose purpose,
                                ConsentRecord.Status status, String source, String evidenceRef, Instant recordedAt) {
        principal.require(Permission.CONSENT_WRITE);
        requireCustomer(principal, customerId);
        if (source == null || source.isBlank() || source.length() > 64) {
            throw Validation.invalid("source", "invalid_length");
        }
        if (evidenceRef != null && evidenceRef.length() > 512) {
            throw Validation.invalid("evidence_ref", "invalid_length");
        }
        Instant now = clock.instant();
        Instant at = recordedAt != null ? recordedAt : now;
        if (at.isAfter(now.plus(MAX_FUTURE_SKEW))) {
            throw Validation.invalid("recorded_at", "in_future");
        }
        UUID id = ids.newUuid();
        jdbc.sql("""
                INSERT INTO consent_records (id, tenant_id, customer_id, channel, purpose, status, source, evidence_ref, recorded_at)
                VALUES (:id, :t, :c, :ch, :p, :s, :src, :ev, :at)
                """)
                .param("id", id).param("t", principal.tenant()).param("c", customerId)
                .param("ch", channel.dbValue()).param("p", purpose.dbValue()).param("s", status.dbValue())
                .param("src", source).param("ev", evidenceRef).param("at", Times.utc(at))
                .update();
        audit.record(principal, "consent." + status.dbValue(), "customer", customerId,
                Map.of("channel", channel.dbValue(), "purpose", purpose.dbValue(), "source", source));
        return jdbc.sql("SELECT * FROM consent_records WHERE id = :id").param("id", id).query(MAPPER).single();
    }

    public List<ConsentRecord> history(TenantPrincipal principal, UUID customerId) {
        principal.require(Permission.CUSTOMERS_READ);
        requireCustomer(principal, customerId);
        return jdbc.sql("""
                SELECT * FROM consent_records WHERE tenant_id = :t AND customer_id = :c
                ORDER BY recorded_at DESC, created_at DESC
                """)
                .param("t", principal.tenant()).param("c", customerId).query(MAPPER).list();
    }

    /**
     * Deterministic dispatch-time policy check. Takes a tenant id (not a principal) because the
     * worker calls it on behalf of the platform; it never trusts AI or client input.
     */
    public PolicyDecision evaluate(TenantId tenantId, UUID customerId, Channel channel, MessagePurpose purpose) {
        Optional<ConsentRecord.Status> latest = jdbc.sql("""
                SELECT status FROM consent_records
                WHERE tenant_id = :t AND customer_id = :c AND channel = :ch AND purpose = :p
                ORDER BY recorded_at DESC, created_at DESC LIMIT 1
                """)
                .param("t", tenantId.value()).param("c", customerId).param("ch", channel.dbValue())
                .param("p", purpose.dbValue())
                .query((rs, n) -> ConsentRecord.Status.valueOf(rs.getString("status").toUpperCase(Locale.ROOT)))
                .optional();
        boolean suppressed = channel == Channel.SMS && isPhoneSuppressed(tenantId.value(), customerId);
        return ConsentRules.decide(purpose, latest, suppressed);
    }

    /** Adds an address to the tenant suppression list (idempotent). */
    @Transactional
    public void suppress(TenantId tenantId, Channel channel, String address, String reason) {
        jdbc.sql("""
                INSERT INTO suppressions (id, tenant_id, channel, address_hash, reason)
                VALUES (:id, :t, :ch, :h, :r) ON CONFLICT (tenant_id, channel, address_hash) DO NOTHING
                """)
                .param("id", ids.newUuid()).param("t", tenantId.value()).param("ch", channel.dbValue())
                .param("h", addressHash(channel, address)).param("r", reason).update();
    }

    private boolean isPhoneSuppressed(UUID tenantId, UUID customerId) {
        Optional<String> phone = jdbc.sql("SELECT phone_e164 FROM customers WHERE tenant_id = :t AND id = :c")
                .param("t", tenantId).param("c", customerId).query(String.class).optional();
        if (phone.isEmpty()) {
            return false;
        }
        return jdbc.sql("SELECT count(*) FROM suppressions WHERE tenant_id = :t AND channel = 'sms' AND address_hash = :h")
                .param("t", tenantId).param("h", addressHash(Channel.SMS, phone.get())).query(Long.class).single() > 0;
    }

    static byte[] addressHash(Channel channel, String address) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest((channel.dbValue() + ":" + address).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void requireCustomer(TenantPrincipal principal, UUID customerId) {
        boolean exists = jdbc.sql("SELECT count(*) FROM customers WHERE tenant_id = :t AND id = :c")
                .param("t", principal.tenant()).param("c", customerId).query(Long.class).single() > 0;
        if (!exists) {
            throw ApplicationException.notFound("Customer");
        }
    }
}
