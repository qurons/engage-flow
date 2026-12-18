package uz.engageflow.platform.audit;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.ActorType;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.support.Cursor;
import uz.engageflow.platform.support.Page;

/**
 * Append-only audit trail (FR-070..072). Callers record inside their own transaction so the
 * audit row commits or rolls back together with the change it describes. Metadata must not
 * contain secrets or personal data.
 */
@Service
public class AuditService {

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final JsonMapper json;
    private final Clock clock;

    public AuditService(JdbcClient jdbc, PublicIds ids, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.json = json;
        this.clock = clock;
    }

    public void record(TenantPrincipal actor, String action, String targetType, UUID targetId, Map<String, ?> metadata) {
        insert(actor.tenant(), actor.actorType(), actor.actorId(), action, targetType, targetId, metadata);
    }

    public void recordUserAction(UUID tenantId, UUID userId, String action, String targetType, UUID targetId,
                                 Map<String, ?> metadata) {
        insert(tenantId, ActorType.USER, userId, action, targetType, targetId, metadata);
    }

    private void insert(UUID tenantId, ActorType actorType, UUID actorId, String action, String targetType,
                        UUID targetId, Map<String, ?> metadata) {
        jdbc.sql("""
                INSERT INTO audit_logs (id, tenant_id, actor_type, actor_id, action, target_type, target_id,
                                        request_id, metadata, created_at)
                VALUES (:id, :tenant, :actorType, :actorId, :action, :targetType, :targetId,
                        :requestId, CAST(:metadata AS jsonb), :createdAt)
                """)
                .param("id", ids.newUuid())
                .param("tenant", tenantId)
                .param("actorType", actorType.dbValue())
                .param("actorId", actorId)
                .param("action", action)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .param("requestId", MDC.get("request_id"))
                .param("metadata", json.writeValueAsString(metadata == null ? Map.of() : metadata))
                .param("createdAt", OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC))
                .update();
    }

    public Page<AuditEntry> list(TenantPrincipal principal, String cursor, int limit) {
        principal.require(Permission.AUDIT_READ);
        UUID after = Cursor.decode(cursor);
        List<AuditEntry> rows = jdbc.sql("""
                SELECT id, actor_type, actor_id, action, target_type, target_id, request_id,
                       metadata::text AS metadata, created_at
                FROM audit_logs
                WHERE tenant_id = :tenant AND (CAST(:after AS uuid) IS NULL OR id < :after)
                ORDER BY id DESC
                LIMIT :limit
                """)
                .param("tenant", principal.tenant())
                .param("after", after)
                .param("limit", limit + 1)
                .query((rs, n) -> new AuditEntry(
                        rs.getObject("id", UUID.class),
                        rs.getString("actor_type"),
                        rs.getObject("actor_id", UUID.class),
                        rs.getString("action"),
                        rs.getString("target_type"),
                        rs.getObject("target_id", UUID.class),
                        rs.getString("request_id"),
                        json.readValue(rs.getString("metadata"), new tools.jackson.core.type.TypeReference<Map<String, Object>>() {
                        }),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
        return Page.of(rows, limit, AuditEntry::id);
    }
}
