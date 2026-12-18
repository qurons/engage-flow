package uz.engageflow.platform.webhook;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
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
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.kernel.TenantId;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.audit.AuditService;
import uz.engageflow.platform.support.Cursor;
import uz.engageflow.platform.support.Page;
import uz.engageflow.platform.support.Times;
import uz.engageflow.platform.support.Validation;

/**
 * Outbound webhook endpoints, secrets and the delivery queue (FR-061). Other modules call
 * {@link #publish} inside their own transaction; {@link WebhookDispatcher} delivers asynchronously.
 */
@Service
public class WebhookService {

    /** Event types a tenant can subscribe to. Messaging adds message.* events as it emits them. */
    public static final Set<String> EVENT_TYPES = Set.of(
            "campaign.launched", "campaign.cancelled",
            "message.accepted", "message.delivered", "message.failed",
            "consent.changed");
    public static final Duration ROTATION_OVERLAP = Duration.ofHours(24);
    private static final int MAX_ENDPOINTS_PER_TENANT = 20;

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final JsonMapper json;
    private final SecretBox secrets;
    private final UrlGuard urlGuard;
    private final AuditService audit;
    private final Clock clock;

    public WebhookService(JdbcClient jdbc, PublicIds ids, JsonMapper json, SecretBox secrets, UrlGuard urlGuard,
                          AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.json = json;
        this.secrets = secrets;
        this.urlGuard = urlGuard;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public WebhookEndpoint.WithSecret create(TenantPrincipal principal, String url, String description,
                                             List<String> eventTypes) {
        principal.require(Permission.WEBHOOKS_MANAGE);
        String cleanUrl = urlGuard.validate(url, "url").toString();
        String[] types = eventTypes(eventTypes);
        Long count = jdbc.sql("SELECT count(*) FROM webhook_endpoints WHERE tenant_id = :tenant AND status = 'active'")
                .param("tenant", principal.tenant()).query(Long.class).single();
        if (count >= MAX_ENDPOINTS_PER_TENANT) {
            throw Validation.invalid("url", "too_many_endpoints");
        }
        UUID id = ids.newUuid();
        Instant now = clock.instant();
        jdbc.sql("""
                INSERT INTO webhook_endpoints (id, tenant_id, url, description, event_types, created_at, updated_at)
                VALUES (:id, :tenant, :url, :description, :types, :now, :now)
                """)
                .param("id", id).param("tenant", principal.tenant()).param("url", cleanUrl)
                .param("description", description(description)).param("types", types)
                .param("now", Times.utc(now))
                .update();
        String secret = addSecret(principal.tenantId(), id, now);
        audit.record(principal, "webhook_endpoint.created", "webhook_endpoint", id, Map.of("event_types", List.of(types)));
        return new WebhookEndpoint.WithSecret(find(principal.tenantId(), id).orElseThrow(), secret);
    }

    @Transactional
    public WebhookEndpoint update(TenantPrincipal principal, UUID endpointId, String url, String description,
                                  List<String> eventTypes, String status) {
        principal.require(Permission.WEBHOOKS_MANAGE);
        WebhookEndpoint current = get(principal, endpointId);
        String newUrl = url == null ? current.url() : urlGuard.validate(url, "url").toString();
        String[] types = eventTypes == null ? current.eventTypes().toArray(String[]::new) : eventTypes(eventTypes);
        String newStatus = status == null ? current.status() : status;
        if (!newStatus.equals("active") && !newStatus.equals("disabled")) {
            throw Validation.invalid("status", "invalid_value");
        }
        jdbc.sql("""
                UPDATE webhook_endpoints SET url = :url, description = :description, event_types = :types,
                       status = :status, updated_at = :now
                WHERE tenant_id = :tenant AND id = :id
                """)
                .param("url", newUrl)
                .param("description", description == null ? current.description() : description(description))
                .param("types", types).param("status", newStatus).param("now", Times.utc(clock.instant()))
                .param("tenant", principal.tenant()).param("id", endpointId)
                .update();
        audit.record(principal, "webhook_endpoint.updated", "webhook_endpoint", endpointId, Map.of("status", newStatus));
        return find(principal.tenantId(), endpointId).orElseThrow();
    }

    /**
     * Issues a new secret. The previous ones stay valid for {@link #ROTATION_OVERLAP}, and until then
     * deliveries carry a signature for each, so receivers can switch without downtime.
     */
    @Transactional
    public WebhookEndpoint.WithSecret rotateSecret(TenantPrincipal principal, UUID endpointId) {
        principal.require(Permission.WEBHOOKS_MANAGE);
        WebhookEndpoint endpoint = get(principal, endpointId);
        Instant now = clock.instant();
        jdbc.sql("""
                UPDATE webhook_secrets SET expires_at = :expires
                WHERE tenant_id = :tenant AND endpoint_id = :id AND (expires_at IS NULL OR expires_at > :expires)
                """)
                .param("expires", Times.utc(now.plus(ROTATION_OVERLAP)))
                .param("tenant", principal.tenant()).param("id", endpointId)
                .update();
        String secret = addSecret(principal.tenantId(), endpointId, now);
        audit.record(principal, "webhook_endpoint.secret_rotated", "webhook_endpoint", endpointId, Map.of());
        return new WebhookEndpoint.WithSecret(endpoint, secret);
    }

    public WebhookEndpoint get(TenantPrincipal principal, UUID endpointId) {
        principal.require(Permission.WEBHOOKS_MANAGE);
        return find(principal.tenantId(), endpointId).orElseThrow(() -> notFound("Webhook endpoint not found"));
    }

    public Page<WebhookEndpoint> list(TenantPrincipal principal, String cursor, int limit) {
        principal.require(Permission.WEBHOOKS_MANAGE);
        List<WebhookEndpoint> rows = jdbc.sql("""
                        SELECT * FROM webhook_endpoints
                        WHERE tenant_id = :tenant AND (CAST(:after AS uuid) IS NULL OR id < :after)
                        ORDER BY id DESC LIMIT :limit
                        """)
                .param("tenant", principal.tenant()).param("after", Cursor.decode(cursor)).param("limit", limit + 1)
                .query(ENDPOINT).list();
        return Page.of(rows, limit, WebhookEndpoint::id);
    }

    public Page<WebhookEndpoint.Delivery> deliveries(TenantPrincipal principal, UUID endpointId, String cursor, int limit) {
        get(principal, endpointId);
        List<WebhookEndpoint.Delivery> rows = jdbc.sql("""
                        SELECT * FROM webhook_deliveries
                        WHERE tenant_id = :tenant AND endpoint_id = :endpoint
                          AND (CAST(:after AS uuid) IS NULL OR id < :after)
                        ORDER BY id DESC LIMIT :limit
                        """)
                .param("tenant", principal.tenant()).param("endpoint", endpointId)
                .param("after", Cursor.decode(cursor)).param("limit", limit + 1)
                .query(DELIVERY).list();
        return Page.of(rows, limit, WebhookEndpoint.Delivery::id);
    }

    public List<WebhookEndpoint.Attempt> attempts(TenantPrincipal principal, UUID endpointId, UUID deliveryId) {
        delivery(principal, endpointId, deliveryId);
        return jdbc.sql("""
                        SELECT * FROM webhook_delivery_attempts WHERE tenant_id = :tenant AND delivery_id = :id
                        ORDER BY attempt_no
                        """)
                .param("tenant", principal.tenant()).param("id", deliveryId)
                .query((rs, n) -> new WebhookEndpoint.Attempt(rs.getInt("attempt_no"),
                        (Integer) rs.getObject("status_code"), rs.getString("error"), rs.getInt("duration_ms"),
                        Times.instant(rs, "attempted_at")))
                .list();
    }

    /** Manual replay: queue the same delivery (same webhook-id) for an immediate new attempt. */
    @Transactional
    public WebhookEndpoint.Delivery replay(TenantPrincipal principal, UUID endpointId, UUID deliveryId) {
        delivery(principal, endpointId, deliveryId);
        jdbc.sql("""
                UPDATE webhook_deliveries SET status = 'pending', next_attempt_at = :now
                WHERE tenant_id = :tenant AND id = :id
                """)
                .param("now", Times.utc(clock.instant())).param("tenant", principal.tenant()).param("id", deliveryId)
                .update();
        audit.record(principal, "webhook_delivery.replayed", "webhook_delivery", deliveryId, Map.of());
        return delivery(principal, endpointId, deliveryId);
    }

    /**
     * Fans an event out to every active endpoint of the tenant subscribed to {@code eventType}.
     * Call inside the transaction that produced the event so both commit together.
     *
     * @return the event id (shared by all deliveries of this event)
     */
    @Transactional
    public UUID publish(TenantId tenant, String eventType, Map<String, ?> data) {
        if (!EVENT_TYPES.contains(eventType)) {
            throw new IllegalArgumentException("unknown webhook event type " + eventType);
        }
        UUID eventId = ids.newUuid();
        Instant now = clock.instant();
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("id", PublicIds.format("wev", eventId));
        envelope.put("type", eventType);
        envelope.put("created_at", now.toString());
        envelope.put("data", data);
        String payload = json.writeValueAsString(envelope);
        List<UUID> endpoints = jdbc.sql("""
                        SELECT id FROM webhook_endpoints
                        WHERE tenant_id = :tenant AND status = 'active' AND :type = ANY(event_types)
                        """)
                .param("tenant", tenant.value()).param("type", eventType).query(UUID.class).list();
        for (UUID endpoint : endpoints) {
            jdbc.sql("""
                    INSERT INTO webhook_deliveries (id, tenant_id, endpoint_id, event_id, event_type, payload,
                                                    next_attempt_at, created_at)
                    VALUES (:id, :tenant, :endpoint, :event, :type, CAST(:payload AS jsonb), :now, :now)
                    ON CONFLICT (endpoint_id, event_id) DO NOTHING
                    """)
                    .param("id", ids.newUuid()).param("tenant", tenant.value()).param("endpoint", endpoint)
                    .param("event", eventId).param("type", eventType).param("payload", payload)
                    .param("now", Times.utc(now))
                    .update();
        }
        return eventId;
    }

    /** Live plaintext secrets of an endpoint, newest first (for the dispatcher). */
    List<String> liveSecrets(UUID tenant, UUID endpointId) {
        return jdbc.sql("""
                        SELECT encrypted_secret FROM webhook_secrets
                        WHERE tenant_id = :tenant AND endpoint_id = :id AND (expires_at IS NULL OR expires_at > :now)
                        ORDER BY created_at DESC
                        """)
                .param("tenant", tenant).param("id", endpointId).param("now", Times.utc(clock.instant()))
                .query((rs, n) -> secrets.open(rs.getBytes(1)))
                .list();
    }

    public Optional<WebhookEndpoint> find(TenantId tenant, UUID endpointId) {
        return jdbc.sql("SELECT * FROM webhook_endpoints WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant.value()).param("id", endpointId).query(ENDPOINT).optional();
    }

    private WebhookEndpoint.Delivery delivery(TenantPrincipal principal, UUID endpointId, UUID deliveryId) {
        get(principal, endpointId);
        return jdbc.sql("SELECT * FROM webhook_deliveries WHERE tenant_id = :tenant AND endpoint_id = :e AND id = :id")
                .param("tenant", principal.tenant()).param("e", endpointId).param("id", deliveryId)
                .query(DELIVERY).optional().orElseThrow(() -> notFound("Webhook delivery not found"));
    }

    private String addSecret(TenantId tenant, UUID endpointId, Instant now) {
        String secret = WebhookSigner.newSecret();
        jdbc.sql("""
                INSERT INTO webhook_secrets (id, tenant_id, endpoint_id, encrypted_secret, created_at)
                VALUES (:id, :tenant, :endpoint, :secret, :now)
                """)
                .param("id", ids.newUuid()).param("tenant", tenant.value()).param("endpoint", endpointId)
                .param("secret", secrets.seal(secret)).param("now", Times.utc(now))
                .update();
        return secret;
    }

    private static String[] eventTypes(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            throw Validation.invalid("event_types", "required");
        }
        Set<String> out = new LinkedHashSet<>();
        for (String t : requested) {
            if (!EVENT_TYPES.contains(t)) {
                throw Validation.invalid("event_types", "unknown_event_type");
            }
            out.add(t);
        }
        return out.toArray(String[]::new);
    }

    private static String description(String description) {
        if (description != null && description.length() > 500) {
            throw Validation.invalid("description", "invalid_length");
        }
        return description;
    }

    private static ApplicationException notFound(String message) {
        return new ApplicationException(ErrorCode.RESOURCE_NOT_FOUND, message);
    }

    private static final RowMapper<WebhookEndpoint> ENDPOINT = (rs, n) -> new WebhookEndpoint(
            rs.getObject("id", UUID.class), rs.getString("url"), rs.getString("description"),
            Arrays.asList((String[]) rs.getArray("event_types").getArray()), rs.getString("status"),
            Times.instant(rs, "created_at"), Times.instant(rs, "updated_at"));

    static final RowMapper<WebhookEndpoint.Delivery> DELIVERY = (rs, n) -> new WebhookEndpoint.Delivery(
            rs.getObject("id", UUID.class), rs.getObject("endpoint_id", UUID.class),
            rs.getObject("event_id", UUID.class), rs.getString("event_type"), rs.getString("status"),
            rs.getInt("attempts"), Times.instant(rs, "next_attempt_at"), (Integer) rs.getObject("last_status_code"),
            rs.getString("last_error"), Times.instant(rs, "delivered_at"), Times.instant(rs, "created_at"));
}
