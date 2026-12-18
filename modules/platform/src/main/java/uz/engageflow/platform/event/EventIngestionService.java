package uz.engageflow.platform.event;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ApplicationException.FieldIssue;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.outbox.OutboxWriter;
import uz.engageflow.platform.support.Times;

/**
 * Event ingestion (FR-020..024). In one transaction: claim the Idempotency-Key, store the event
 * and append {@code event.accepted} to the outbox. The 202 response therefore means "durably
 * accepted" (NFR-004). Replaying a key with the same body returns the stored response; the same
 * key with a different body is IDEMPOTENCY_CONFLICT. Concurrent requests with one key serialize
 * on the idempotency primary key, so exactly one event is created.
 */
@Service
public class EventIngestionService {

    public static final String SCOPE = "POST /v1/events";
    public static final String OUTBOX_EVENT_ACCEPTED = "event.accepted";

    private static final Pattern EVENT_NAME = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*$");
    private static final Pattern KEY = Pattern.compile("^[\\x21-\\x7E]{1,255}$");
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    private static final Duration MAX_FUTURE_SKEW = Duration.ofMinutes(5);
    private static final int MAX_PROPERTIES_BYTES = 32 * 1024;

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final JsonMapper json;
    private final OutboxWriter outbox;
    private final Clock clock;

    public EventIngestionService(JdbcClient jdbc, PublicIds ids, JsonMapper json, OutboxWriter outbox, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.json = json;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    public EventAccepted ingest(TenantPrincipal principal, String idempotencyKey, EventRequest request) {
        principal.require(Permission.EVENTS_WRITE);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String propertiesJson = validate(idempotencyKey, request, now);
        UUID tenant = principal.tenant();
        byte[] requestHash = hash(request);

        int claimed = jdbc.sql("""
                INSERT INTO idempotency_records (tenant_id, operation_scope, idempotency_key, request_hash,
                                                 created_at, expires_at)
                VALUES (:tenant, :scope, :key, :hash, :now, :expires)
                ON CONFLICT (tenant_id, idempotency_key, operation_scope) DO NOTHING
                """)
                .param("tenant", tenant).param("scope", SCOPE).param("key", idempotencyKey)
                .param("hash", requestHash).param("now", Times.utc(now))
                .param("expires", Times.utc(now.plus(IDEMPOTENCY_TTL)))
                .update();
        if (claimed == 0) {
            return replay(tenant, idempotencyKey, requestHash, now);
        }

        String eventKey = request.eventId() != null ? request.eventId() : idempotencyKey;
        UUID customerId = request.externalCustomerId() == null ? null : jdbc.sql(
                        "SELECT id FROM customers WHERE tenant_id = :tenant AND external_id = :ext")
                .param("tenant", tenant).param("ext", request.externalCustomerId())
                .query(UUID.class).optional().orElse(null);

        UUID newId = ids.newUuid();
        Optional<UUID> inserted = jdbc.sql("""
                INSERT INTO events (id, tenant_id, event_key, event_name, customer_id, external_customer_id,
                                    occurred_at, received_at, properties, request_id)
                VALUES (:id, :tenant, :key, :name, :customer, :ext, :occurred, :received,
                        CAST(:props AS jsonb), :requestId)
                ON CONFLICT (tenant_id, event_key) DO NOTHING
                RETURNING id
                """)
                .param("id", newId).param("tenant", tenant).param("key", eventKey)
                .param("name", request.eventName()).param("customer", customerId)
                .param("ext", request.externalCustomerId())
                .param("occurred", Times.utc(request.occurredAt())).param("received", Times.utc(now))
                .param("props", propertiesJson).param("requestId", MDC.get("request_id"))
                .query(UUID.class).optional();

        EventAccepted result;
        if (inserted.isPresent()) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("event_id", newId.toString());
            payload.put("event_name", request.eventName());
            payload.put("customer_id", customerId == null ? null : customerId.toString());
            payload.put("occurred_at", request.occurredAt().toString());
            payload.put("received_at", now.toString());
            outbox.append(tenant, "event", newId, OUTBOX_EVENT_ACCEPTED, payload);
            result = new EventAccepted(PublicIds.format("evt", newId), eventKey, "accepted", now, false, false);
        } else {
            // Same event_id already ingested under another Idempotency-Key: no second business event.
            Map<String, Object> existing = jdbc.sql(
                            "SELECT id, received_at FROM events WHERE tenant_id = :tenant AND event_key = :key")
                    .param("tenant", tenant).param("key", eventKey)
                    .query((rs, n) -> Map.<String, Object>of("id", rs.getObject("id", UUID.class),
                            "received_at", Times.instant(rs, "received_at")))
                    .single();
            result = new EventAccepted(PublicIds.format("evt", (UUID) existing.get("id")), eventKey, "accepted",
                    (Instant) existing.get("received_at"), true, false);
        }

        jdbc.sql("""
                UPDATE idempotency_records SET response_status = 202, response_body = CAST(:body AS jsonb)
                WHERE tenant_id = :tenant AND operation_scope = :scope AND idempotency_key = :key
                """)
                .param("body", json.writeValueAsString(result)).param("tenant", tenant).param("scope", SCOPE)
                .param("key", idempotencyKey).update();
        return result;
    }

    private EventAccepted replay(UUID tenant, String key, byte[] requestHash, Instant now) {
        record Stored(byte[] hash, String body, Instant expiresAt) {
        }
        Stored stored = jdbc.sql("""
                SELECT request_hash, response_body::text AS body, expires_at FROM idempotency_records
                WHERE tenant_id = :tenant AND operation_scope = :scope AND idempotency_key = :key
                """)
                .param("tenant", tenant).param("scope", SCOPE).param("key", key)
                .query((rs, n) -> new Stored(rs.getBytes("request_hash"), rs.getString("body"),
                        Times.instant(rs, "expires_at")))
                .single();
        if (!Arrays.equals(stored.hash(), requestHash)) {
            throw new ApplicationException(ErrorCode.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key was already used with a different request body");
        }
        if (stored.body() == null) {
            // Cannot happen after commit (record and response are written in one transaction).
            throw new ApplicationException(ErrorCode.IDEMPOTENCY_CONFLICT, "Request with this key is in progress");
        }
        return json.readValue(stored.body(), EventAccepted.class).asReplay();
    }

    private String validate(String key, EventRequest r, Instant now) {
        List<FieldIssue> issues = new ArrayList<>();
        if (key == null || key.isBlank()) {
            issues.add(new FieldIssue("Idempotency-Key", "required"));
        } else if (!KEY.matcher(key).matches()) {
            issues.add(new FieldIssue("Idempotency-Key", "invalid_format"));
        }
        if (r.eventId() != null && !KEY.matcher(r.eventId()).matches()) {
            issues.add(new FieldIssue("event_id", "invalid_format"));
        }
        if (r.eventName() == null || r.eventName().isBlank()) {
            issues.add(new FieldIssue("event_name", "required"));
        } else if (r.eventName().length() > 100 || !EVENT_NAME.matcher(r.eventName()).matches()) {
            issues.add(new FieldIssue("event_name", "invalid_format"));
        }
        if (r.externalCustomerId() != null
                && (r.externalCustomerId().isBlank() || r.externalCustomerId().length() > 255)) {
            issues.add(new FieldIssue("external_customer_id", "invalid_length"));
        }
        if (r.occurredAt() == null) {
            issues.add(new FieldIssue("occurred_at", "required"));
        } else if (r.occurredAt().isAfter(now.plus(MAX_FUTURE_SKEW))) {
            issues.add(new FieldIssue("occurred_at", "in_future"));
        }
        String props = json.writeValueAsString(r.properties() == null ? Map.of() : r.properties());
        if (props.getBytes(StandardCharsets.UTF_8).length > MAX_PROPERTIES_BYTES) {
            issues.add(new FieldIssue("properties", "too_large"));
        }
        if (!issues.isEmpty()) {
            throw new ApplicationException(ErrorCode.VALIDATION_ERROR, "Request validation failed", issues);
        }
        return props;
    }

    /** SHA-256 over a canonical (key-sorted) JSON form, so property order does not matter. */
    private byte[] hash(EventRequest r) {
        Map<String, Object> canonical = new TreeMap<>();
        canonical.put("event_id", r.eventId());
        canonical.put("event_name", r.eventName());
        canonical.put("external_customer_id", r.externalCustomerId());
        canonical.put("occurred_at", r.occurredAt().toString());
        canonical.put("properties", sorted(r.properties() == null ? Map.of() : r.properties()));
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(canonical).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object sorted(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new TreeMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), sorted(v)));
            return out;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(EventIngestionService::sorted).toList();
        }
        return value;
    }
}
