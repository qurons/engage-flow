package uz.engageflow.platform.messaging;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.support.Cursor;
import uz.engageflow.platform.support.Page;
import uz.engageflow.platform.support.Validation;

/**
 * Creates messages and answers status queries (FR-040, FR-044). Creation runs validation and the
 * dispatch policy synchronously, so a new message ends in QUEUED or REJECTED_POLICY within the
 * caller's transaction; the worker's {@link MessageDispatcher} picks QUEUED rows up.
 */
@Service
public class MessageService {

    private static final Pattern E164 = Pattern.compile("^\\+[1-9][0-9]{6,14}$");
    private static final Pattern TELEGRAM_CHAT = Pattern.compile("^-?[0-9]{1,20}$");

    private final MessageStore store;
    private final DispatchPolicy policy;
    private final JdbcClient jdbc;

    public MessageService(MessageStore store, DispatchPolicy policy, JdbcClient jdbc) {
        this.store = store;
        this.policy = policy;
        this.jdbc = jdbc;
    }

    /** Idempotent: the same (tenant, idempotency key) returns the existing message. */
    @Transactional
    public Message create(CreateMessageCommand cmd) {
        Optional<Message> existing = store.findByIdempotencyKey(cmd.tenantId(), cmd.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        if (cmd.body() == null || cmd.body().isBlank()) {
            throw Validation.invalid("body", "required");
        }
        if (cmd.body().length() > 4096) {
            throw Validation.invalid("body", "invalid_length");
        }
        String recipient = cmd.recipient();
        if (recipient == null && cmd.channel() == Channel.SMS) {
            recipient = jdbc.sql("SELECT phone_e164 FROM customers WHERE tenant_id = :tenant AND id = :id")
                    .param("tenant", cmd.tenantId()).param("id", cmd.customerId())
                    .query((rs, n) -> Optional.ofNullable(rs.getString(1))).optional()
                    .orElseThrow(() -> ApplicationException.notFound("Customer"))
                    .orElse(null);
        }
        Optional<UUID> inserted = store.insertCreated(cmd, recipient, MDC.get("request_id"));
        if (inserted.isEmpty()) {
            // Lost a race with a concurrent create using the same key.
            return store.findByIdempotencyKey(cmd.tenantId(), cmd.idempotencyKey()).orElseThrow();
        }
        UUID id = inserted.get();
        UUID tenant = cmd.tenantId();

        String invalid = validateRecipient(cmd.channel(), recipient);
        if (invalid != null) {
            store.transition(tenant, id, MessageStatus.CREATED, MessageStatus.REJECTED_POLICY, invalid);
            return store.find(tenant, id).orElseThrow();
        }
        store.transition(tenant, id, MessageStatus.CREATED, MessageStatus.VALIDATED, null);

        PolicyDecision decision = policy.evaluate(tenant, cmd.customerId(), cmd.channel(), cmd.purpose());
        if (!decision.allowed()) {
            store.transition(tenant, id, MessageStatus.VALIDATED, MessageStatus.REJECTED_POLICY, decision.reason());
            return store.find(tenant, id).orElseThrow();
        }
        store.transition(tenant, id, MessageStatus.VALIDATED, MessageStatus.POLICY_APPROVED, null);
        store.transition(tenant, id, MessageStatus.POLICY_APPROVED, MessageStatus.QUEUED, null,
                Map.of("next_attempt_at", cmd.notBefore() != null && cmd.notBefore().isAfter(store.now())
                        ? cmd.notBefore() : store.now()));
        return store.find(tenant, id).orElseThrow();
    }

    /** Cancels a message that has not been handed to a provider yet. */
    @Transactional
    public boolean cancel(UUID tenantId, UUID messageId, String reason) {
        Message m = store.find(tenantId, messageId).orElseThrow(() -> ApplicationException.notFound("Message"));
        if (!m.status().canMoveTo(MessageStatus.CANCELLED)) {
            return false;
        }
        return store.transition(tenantId, messageId, m.status(), MessageStatus.CANCELLED, reason);
    }

    @Transactional(readOnly = true)
    public MessageDetails get(TenantPrincipal principal, String publicId) {
        principal.require(Permission.MESSAGES_READ);
        UUID id = PublicIds.parse("msg", publicId);
        Message m = store.find(principal.tenant(), id).orElseThrow(() -> ApplicationException.notFound("Message"));
        return new MessageDetails(m, store.history(principal.tenant(), id), store.attempts(principal.tenant(), id));
    }

    /** Counts for a campaign; accepted-by-provider is never counted as delivered (SRS section 4). */
    @Transactional(readOnly = true)
    public MessageStats campaignStats(UUID tenantId, UUID campaignId) {
        return jdbc.sql("""
                SELECT count(*) AS total,
                       count(*) FILTER (WHERE status IN ('CREATED','VALIDATED','POLICY_APPROVED','QUEUED','PROCESSING',
                                                         'RETRY_SCHEDULED')) AS queued,
                       count(*) FILTER (WHERE status = 'ACCEPTED_BY_PROVIDER') AS accepted,
                       count(*) FILTER (WHERE status = 'DELIVERED') AS delivered,
                       count(*) FILTER (WHERE status IN ('FAILED_PERMANENT','REJECTED_POLICY','EXPIRED','CANCELLED')) AS failed,
                       count(*) FILTER (WHERE status = 'DELIVERY_UNKNOWN') AS unknown
                FROM messages WHERE tenant_id = :tenant AND campaign_id = :campaign
                """)
                .param("tenant", tenantId).param("campaign", campaignId)
                .query((rs, n) -> new MessageStats(rs.getLong("total"), rs.getLong("queued"), rs.getLong("accepted"),
                        rs.getLong("delivered"), rs.getLong("failed"), rs.getLong("unknown")))
                .single();
    }

    public record MessageStats(long total, long queued, long accepted, long delivered, long failed, long unknown) {
    }

    /** Keyset-paginated list, newest first; every filter is optional. */
    @Transactional(readOnly = true)
    public Page<Message> list(TenantPrincipal principal, UUID campaignId, UUID customerId, MessageStatus status,
                              String cursor, int limit) {
        principal.require(Permission.MESSAGES_READ);
        UUID after = Cursor.decode(cursor);
        List<Message> rows = jdbc.sql("""
                SELECT * FROM messages
                WHERE tenant_id = :tenant
                  AND (CAST(:campaign AS uuid) IS NULL OR campaign_id = :campaign)
                  AND (CAST(:customer AS uuid) IS NULL OR customer_id = :customer)
                  AND (CAST(:status AS text) IS NULL OR status = :status)
                  AND (CAST(:after AS uuid) IS NULL OR id < :after)
                ORDER BY id DESC
                LIMIT :limit
                """)
                .param("tenant", principal.tenant()).param("campaign", campaignId).param("customer", customerId)
                .param("status", status == null ? null : status.name()).param("after", after)
                .param("limit", limit + 1)
                .query(MessageStore.MAPPER).list();
        return Page.of(rows, limit, Message::id);
    }

    private static String validateRecipient(Channel channel, String recipient) {
        if (recipient == null || recipient.isBlank()) {
            return "recipient_missing";
        }
        boolean ok = switch (channel) {
            case SMS -> E164.matcher(recipient).matches();
            case TELEGRAM -> TELEGRAM_CHAT.matcher(recipient).matches();
        };
        return ok ? null : "recipient_invalid";
    }

    public record MessageDetails(Message message, List<MessageStore.StatusChange> history,
                                 List<MessageStore.Attempt> attempts) {
    }
}
