package uz.engageflow.platform.tenancy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.kernel.TenantId;
import uz.engageflow.platform.access.Role;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.audit.AuditService;
import uz.engageflow.platform.support.Times;
import uz.engageflow.platform.support.Validation;

@Service
public class OrganizationService {

    private static final Pattern SLUG = Pattern.compile("^[a-z0-9][a-z0-9-]{1,62}$");

    static final RowMapper<Organization> MAPPER = (rs, n) -> new Organization(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("slug"), rs.getString("status"),
            rs.getString("country_code"), Times.instant(rs, "created_at"));

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final AuditService audit;

    public OrganizationService(JdbcClient jdbc, PublicIds ids, AuditService audit) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.audit = audit;
    }

    /** FR-002: the creating user becomes the organization owner. */
    @Transactional
    public Organization create(UUID userId, String name, String slug) {
        if (name == null || name.isBlank() || name.length() > 200) {
            throw Validation.invalid("name", "invalid_length");
        }
        if (slug == null || !SLUG.matcher(slug).matches()) {
            throw Validation.invalid("slug", "invalid_format");
        }
        UUID orgId = ids.newUuid();
        try {
            jdbc.sql("INSERT INTO organizations (id, name, slug) VALUES (:id, :name, :slug)")
                    .param("id", orgId).param("name", name.trim()).param("slug", slug).update();
        } catch (DuplicateKeyException e) {
            throw Validation.invalid("slug", "already_taken");
        }
        UUID membershipId = ids.newUuid();
        jdbc.sql("INSERT INTO memberships (id, tenant_id, user_id, role, status) VALUES (:id, :t, :u, 'owner', 'active')")
                .param("id", membershipId).param("t", orgId).param("u", userId).update();
        audit.recordUserAction(orgId, userId, "organization.created", "organization", orgId, Map.of("slug", slug));
        return get(orgId);
    }

    public Organization get(UUID orgId) {
        return jdbc.sql("SELECT * FROM organizations WHERE id = :id").param("id", orgId).query(MAPPER).optional()
                .orElseThrow(() -> new ApplicationException(ErrorCode.TENANT_NOT_FOUND, "Organization not found"));
    }

    public Organization current(TenantPrincipal principal) {
        return get(principal.tenant());
    }

    public List<Organization.WithRole> listForUser(UUID userId) {
        return jdbc.sql("""
                SELECT o.*, m.role FROM organizations o JOIN memberships m ON m.tenant_id = o.id
                WHERE m.user_id = :u AND m.status IN ('active', 'invited') AND o.status = 'active'
                ORDER BY o.created_at
                """)
                .param("u", userId)
                .query((rs, n) -> new Organization.WithRole(MAPPER.mapRow(rs, n), Role.fromDb(rs.getString("role"))))
                .list();
    }

    /**
     * Resolves the principal for a signed-in user acting in an organization. Non-members get
     * TENANT_NOT_FOUND so organization ids cannot be probed. A pending invitation is accepted on
     * the user's first request to that organization.
     */
    @Transactional
    public TenantPrincipal principalFor(UUID userId, UUID orgId) {
        record Row(UUID id, String role, String status) {
        }
        Row m = jdbc.sql("""
                SELECT m.id, m.role, m.status FROM memberships m JOIN organizations o ON o.id = m.tenant_id
                WHERE m.tenant_id = :t AND m.user_id = :u AND m.status IN ('active', 'invited') AND o.status = 'active'
                FOR UPDATE OF m
                """)
                .param("t", orgId).param("u", userId)
                .query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getString("role"), rs.getString("status")))
                .optional()
                .orElseThrow(() -> new ApplicationException(ErrorCode.TENANT_NOT_FOUND, "Organization not found"));
        if ("invited".equals(m.status())) {
            jdbc.sql("UPDATE memberships SET status = 'active', updated_at = now() WHERE id = :id")
                    .param("id", m.id()).update();
            audit.recordUserAction(orgId, userId, "membership.accepted", "membership", m.id(), Map.of());
        }
        return TenantPrincipal.member(new TenantId(orgId), userId, Role.fromDb(m.role()));
    }
}
