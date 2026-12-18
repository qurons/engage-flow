package uz.engageflow.platform.outbox;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.PublicIds;

/**
 * Transactional outbox (ADR-003, FR-023). {@link #append} must run in the caller's transaction so
 * the business change and its event commit or roll back together; it refuses to run without one.
 * Payloads carry ids and facts, not personal data.
 */
@Component
public class OutboxWriter {

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final JsonMapper json;
    private final Clock clock;

    public OutboxWriter(JdbcClient jdbc, PublicIds ids, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID append(UUID tenantId, String aggregateType, UUID aggregateId, String eventType,
                       Map<String, ?> payload) {
        UUID id = ids.newUuid();
        OffsetDateTime now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO outbox_events (id, tenant_id, aggregate_type, aggregate_id, event_type, payload,
                                           correlation_id, created_at, available_at)
                VALUES (:id, :tenant, :aggType, :aggId, :type, CAST(:payload AS jsonb), :corr, :now, :now)
                """)
                .param("id", id)
                .param("tenant", tenantId)
                .param("aggType", aggregateType)
                .param("aggId", aggregateId)
                .param("type", eventType)
                .param("payload", json.writeValueAsString(payload))
                .param("corr", MDC.get("request_id"))
                .param("now", now)
                .update();
        return id;
    }
}
