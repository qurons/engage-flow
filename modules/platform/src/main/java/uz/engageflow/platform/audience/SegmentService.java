package uz.engageflow.platform.audience;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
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

/** Segment definitions (audience module). Counting and snapshots go through {@link AudienceQuery}. */
@Service
public class SegmentService {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final JsonMapper json;
    private final AuditService audit;
    private final Clock clock;

    public SegmentService(JdbcClient jdbc, PublicIds ids, JsonMapper json, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.json = json;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public Segment create(TenantPrincipal principal, String name, Map<String, Object> definition) {
        principal.require(Permission.SEGMENTS_WRITE);
        String cleanName = requireName(name);
        Map<String, Object> def = validate(definition);
        UUID id = ids.newUuid();
        Instant now = clock.instant();
        try {
            jdbc.sql("""
                    INSERT INTO segments (id, tenant_id, name, definition, created_at, updated_at)
                    VALUES (:id, :tenant, :name, CAST(:def AS jsonb), :now, :now)
                    """)
                    .param("id", id).param("tenant", principal.tenant()).param("name", cleanName)
                    .param("def", json.writeValueAsString(def)).param("now", Times.utc(now))
                    .update();
        } catch (DuplicateKeyException e) {
            throw Validation.invalid("name", "already_exists");
        }
        audit.record(principal, "segment.created", "segment", id, Map.of());
        return find(principal.tenantId(), id).orElseThrow();
    }

    /** Replaces the definition and bumps the version; launched campaigns keep their snapshot. */
    @Transactional
    public Segment update(TenantPrincipal principal, UUID segmentId, String name, Map<String, Object> definition) {
        principal.require(Permission.SEGMENTS_WRITE);
        Segment current = find(principal.tenantId(), segmentId).orElseThrow(SegmentService::notFound);
        if (!current.status().equals("active")) {
            throw Validation.invalid("segment", "archived");
        }
        String newName = name == null ? current.name() : requireName(name);
        Map<String, Object> def = definition == null ? current.definition() : validate(definition);
        try {
            jdbc.sql("""
                    UPDATE segments SET name = :name, definition = CAST(:def AS jsonb), version = version + 1,
                           updated_at = :now
                    WHERE tenant_id = :tenant AND id = :id
                    """)
                    .param("name", newName).param("def", json.writeValueAsString(def))
                    .param("now", Times.utc(clock.instant()))
                    .param("tenant", principal.tenant()).param("id", segmentId)
                    .update();
        } catch (DuplicateKeyException e) {
            throw Validation.invalid("name", "already_exists");
        }
        audit.record(principal, "segment.updated", "segment", segmentId, Map.of("version", current.version() + 1));
        return find(principal.tenantId(), segmentId).orElseThrow();
    }

    @Transactional
    public Segment archive(TenantPrincipal principal, UUID segmentId) {
        principal.require(Permission.SEGMENTS_WRITE);
        int n = jdbc.sql("UPDATE segments SET status = 'archived', updated_at = :now WHERE tenant_id = :tenant AND id = :id")
                .param("now", Times.utc(clock.instant())).param("tenant", principal.tenant()).param("id", segmentId)
                .update();
        if (n == 0) {
            throw notFound();
        }
        audit.record(principal, "segment.archived", "segment", segmentId, Map.of());
        return find(principal.tenantId(), segmentId).orElseThrow();
    }

    public Segment get(TenantPrincipal principal, UUID segmentId) {
        principal.require(Permission.SEGMENTS_READ);
        return find(principal.tenantId(), segmentId).orElseThrow(SegmentService::notFound);
    }

    public Page<Segment> list(TenantPrincipal principal, String cursor, int limit) {
        principal.require(Permission.SEGMENTS_READ);
        List<Segment> rows = jdbc.sql("""
                        SELECT * FROM segments
                        WHERE tenant_id = :tenant AND status = 'active'
                          AND (CAST(:after AS uuid) IS NULL OR id < :after)
                        ORDER BY id DESC LIMIT :limit
                        """)
                .param("tenant", principal.tenant()).param("after", Cursor.decode(cursor)).param("limit", limit + 1)
                .query(mapper()).list();
        return Page.of(rows, limit, Segment::id);
    }

    /** Number of customers the segment matches right now (before channel and consent filters). */
    public long count(TenantPrincipal principal, UUID segmentId) {
        Segment segment = get(principal, segmentId);
        SegmentCompiler.Compiled compiled = SegmentCompiler.compile(segment.definition(), json, clock);
        Map<String, Object> params = new HashMap<>(compiled.params());
        params.put("tenant", principal.tenant());
        return jdbc.sql("SELECT count(*) FROM customers c WHERE c.tenant_id = :tenant AND " + compiled.sql())
                .params(params).query(Long.class).single();
    }

    public Optional<Segment> find(TenantId tenant, UUID segmentId) {
        return jdbc.sql("SELECT * FROM segments WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant.value()).param("id", segmentId).query(mapper()).optional();
    }

    private Map<String, Object> validate(Map<String, Object> definition) {
        if (definition == null) {
            throw Validation.invalid("definition", "required");
        }
        SegmentCompiler.compile(definition, json, clock); // throws VALIDATION_ERROR with the failing path
        return definition;
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 200) {
            throw Validation.invalid("name", "invalid_length");
        }
        return name.strip();
    }

    private static ApplicationException notFound() {
        return new ApplicationException(ErrorCode.RESOURCE_NOT_FOUND, "Segment not found");
    }

    private RowMapper<Segment> mapper() {
        return (rs, n) -> new Segment(rs.getObject("id", UUID.class), rs.getString("name"),
                json.readValue(rs.getString("definition"), MAP), rs.getInt("version"), rs.getString("status"),
                Times.instant(rs, "created_at"), Times.instant(rs, "updated_at"));
    }
}
