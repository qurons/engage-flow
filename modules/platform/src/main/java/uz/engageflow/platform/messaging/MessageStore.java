package uz.engageflow.platform.messaging;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.outbox.OutboxWriter;
import uz.engageflow.platform.support.Times;

/**
 * Persistence for messages and the only place that changes their status. Every transition is a
 * compare-and-set on the current status (so two workers or a late receipt cannot both win), is
 * checked against {@link MessageStatus#canMoveTo}, appends to message_status_history and emits
 * {@code message.status_changed} to the outbox for webhooks/analytics.
 */
@Component
public class MessageStore {

    public static final String OUTBOX_STATUS_CHANGED = "message.status_changed";

    static final RowMapper<Message> MAPPER = (rs, n) -> new Message(
            rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
            rs.getObject("customer_id", UUID.class), rs.getObject("campaign_id", UUID.class),
            rs.getObject("event_id", UUID.class), Channel.fromDb(rs.getString("channel")),
            MessagePurpose.fromDb(rs.getString("purpose")), MessageStatus.valueOf(rs.getString("status")),
            rs.getString("status_reason"), rs.getString("recipient"), rs.getString("body"),
            rs.getObject("provider_account_id", UUID.class), rs.getString("provider"),
            rs.getString("provider_message_id"), rs.getInt("attempt_count"),
            Times.instant(rs, "next_attempt_at"), Times.instant(rs, "expires_at"),
            Times.instant(rs, "accepted_at"), Times.instant(rs, "delivered_at"),
            rs.getString("correlation_id"), Times.instant(rs, "created_at"), Times.instant(rs, "updated_at"));

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final OutboxWriter outbox;
    private final Clock clock;

    public MessageStore(JdbcClient jdbc, PublicIds ids, OutboxWriter outbox, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.outbox = outbox;
        this.clock = clock;
    }

    public Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    public Optional<Message> find(UUID tenantId, UUID id) {
        return jdbc.sql("SELECT * FROM messages WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenantId).param("id", id).query(MAPPER).optional();
    }

    public Optional<Message> findByIdempotencyKey(UUID tenantId, String key) {
        return jdbc.sql("SELECT * FROM messages WHERE tenant_id = :tenant AND idempotency_key = :key")
                .param("tenant", tenantId).param("key", key).query(MAPPER).optional();
    }

    /** Inserts in status CREATED; returns empty if the idempotency key already exists. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> insertCreated(CreateMessageCommand cmd, String recipient, String correlationId) {
        UUID id = ids.newUuid();
        Instant now = now();
        Optional<UUID> inserted = jdbc.sql("""
                INSERT INTO messages (id, tenant_id, customer_id, campaign_id, event_id, channel, purpose, status,
                                      idempotency_key, recipient, body, expires_at, correlation_id,
                                      created_at, updated_at)
                VALUES (:id, :tenant, :customer, :campaign, :event, :channel, :purpose, 'CREATED',
                        :key, :recipient, :body, :expires, :corr, :now, :now)
                ON CONFLICT (tenant_id, idempotency_key) DO NOTHING
                RETURNING id
                """)
                .param("id", id).param("tenant", cmd.tenantId()).param("customer", cmd.customerId())
                .param("campaign", cmd.campaignId()).param("event", cmd.eventId())
                .param("channel", cmd.channel().dbValue()).param("purpose", cmd.purpose().dbValue())
                .param("key", cmd.idempotencyKey()).param("recipient", recipient == null ? "" : recipient)
                .param("body", cmd.body()).param("expires", Times.utc(cmd.expiresAt()))
                .param("corr", correlationId).param("now", Times.utc(now))
                .query(UUID.class).optional();
        inserted.ifPresent(m -> history(cmd.tenantId(), m, null, MessageStatus.CREATED, null, now));
        return inserted;
    }

    /**
     * Moves {@code message} from {@code from} to {@code to} if it is still in {@code from}.
     * {@code columns} sets extra message columns (fixed names from this package only).
     *
     * @return false when another actor already changed the status (caller should drop its work)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean transition(UUID tenantId, UUID messageId, MessageStatus from, MessageStatus to, String reason,
                              Map<String, Object> columns) {
        if (!from.canMoveTo(to)) {
            throw new IllegalStateException("Illegal message transition " + from + " -> " + to);
        }
        Instant now = now();
        StringBuilder sql = new StringBuilder(
                "UPDATE messages SET status = :to, status_reason = :reason, updated_at = :now");
        Map<String, Object> params = new LinkedHashMap<>();
        if (to.isTerminal()) {
            sql.append(", final_at = :now, next_attempt_at = NULL");
        }
        columns.forEach((column, value) -> {
            if (!column.matches("[a-z_]+")) {
                throw new IllegalArgumentException(column);
            }
            sql.append(", ").append(column).append(" = :c_").append(column);
            params.put("c_" + column, value instanceof Instant i ? Times.utc(i) : value);
        });
        sql.append(" WHERE tenant_id = :tenant AND id = :id AND status = :from");
        JdbcClient.StatementSpec spec = jdbc.sql(sql.toString())
                .param("to", to.name()).param("reason", reason).param("now", Times.utc(now))
                .param("tenant", tenantId).param("id", messageId).param("from", from.name());
        for (Map.Entry<String, Object> p : params.entrySet()) {
            spec = spec.param(p.getKey(), p.getValue());
        }
        if (spec.update() == 0) {
            return false;
        }
        history(tenantId, messageId, from, to, reason, now);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("message_id", PublicIds.format("msg", messageId));
        payload.put("from", from.apiValue());
        payload.put("status", to.apiValue());
        payload.put("reason", reason);
        payload.put("occurred_at", now.toString());
        outbox.append(tenantId, "message", messageId, OUTBOX_STATUS_CHANGED, payload);
        return true;
    }

    public boolean transition(UUID tenantId, UUID messageId, MessageStatus from, MessageStatus to, String reason) {
        return transition(tenantId, messageId, from, to, reason, Map.of());
    }

    private void history(UUID tenantId, UUID messageId, MessageStatus from, MessageStatus to, String reason,
                         Instant at) {
        jdbc.sql("""
                INSERT INTO message_status_history (id, tenant_id, message_id, from_status, to_status, reason, occurred_at)
                VALUES (:id, :tenant, :message, :from, :to, :reason, :at)
                """)
                .param("id", ids.newUuid()).param("tenant", tenantId).param("message", messageId)
                .param("from", from == null ? null : from.name()).param("to", to.name())
                .param("reason", reason).param("at", Times.utc(at))
                .update();
    }

    public List<StatusChange> history(UUID tenantId, UUID messageId) {
        return jdbc.sql("""
                SELECT from_status, to_status, reason, occurred_at FROM message_status_history
                WHERE tenant_id = :tenant AND message_id = :id ORDER BY occurred_at, id
                """)
                .param("tenant", tenantId).param("id", messageId)
                .query((rs, n) -> new StatusChange(
                        rs.getString("from_status") == null ? null : MessageStatus.valueOf(rs.getString("from_status")),
                        MessageStatus.valueOf(rs.getString("to_status")), rs.getString("reason"),
                        Times.instant(rs, "occurred_at")))
                .list();
    }

    public record StatusChange(MessageStatus from, MessageStatus to, String reason, Instant at) {
    }

    /** One provider submission; {@code outcome} is the message_attempts.outcome value. */
    public record Attempt(int attemptNo, String provider, String providerMessageId, String outcome, String errorCode,
                          String errorDetail, Instant startedAt, Instant finishedAt) {
    }

    public List<Attempt> attempts(UUID tenantId, UUID messageId) {
        return jdbc.sql("""
                SELECT attempt_no, provider, provider_message_id, outcome, error_code, error_detail, started_at,
                       finished_at
                FROM message_attempts WHERE tenant_id = :tenant AND message_id = :id ORDER BY attempt_no
                """)
                .param("tenant", tenantId).param("id", messageId)
                .query((rs, n) -> new Attempt(rs.getInt("attempt_no"), rs.getString("provider"),
                        rs.getString("provider_message_id"), rs.getString("outcome"), rs.getString("error_code"),
                        rs.getString("error_detail"), Times.instant(rs, "started_at"), Times.instant(rs, "finished_at")))
                .list();
    }
}
