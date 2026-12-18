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
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.Role;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.audit.AuditService;
import uz.engageflow.platform.identity.User;
import uz.engageflow.platform.identity.UserService;
import uz.engageflow.platform.support.Times;
import uz.engageflow.platform.support.Validation;

/**
 * FR-003 membership management. Rules: only an owner can grant, change or remove the owner role,
 * and an organization always keeps at least one active owner.
 */
@Service
public class MemberService {

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    static final RowMapper<Member> MAPPER = (rs, n) -> new Member(
            rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("email"),
            rs.getString("display_name"), Role.fromDb(rs.getString("role")), rs.getString("status"),
            Times.instant(rs, "created_at"));

    private static final String SELECT = """
            SELECT m.id, m.user_id, u.email, u.display_name, m.role, m.status, m.created_at
            FROM memberships m JOIN users u ON u.id = m.user_id
            """;

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final UserService users;
    private final AuditService audit;

    public MemberService(JdbcClient jdbc, PublicIds ids, UserService users, AuditService audit) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.users = users;
        this.audit = audit;
    }

    public List<Member> list(TenantPrincipal principal) {
        principal.require(Permission.MEMBERS_READ);
        return jdbc.sql(SELECT + " WHERE m.tenant_id = :t AND m.status <> 'removed' ORDER BY m.created_at")
                .param("t", principal.tenant()).query(MAPPER).list();
    }

    @Transactional
    public Member invite(TenantPrincipal principal, String email, Role role) {
        principal.require(Permission.MEMBERS_MANAGE);
        if (email == null || !EMAIL.matcher(email.trim()).matches()) {
            throw Validation.invalid("email", "invalid_format");
        }
        requireCanAssign(principal, role);
        User user = users.findOrCreateInvitee(email);
        UUID id = ids.newUuid();
        int reactivated = jdbc.sql("""
                UPDATE memberships SET role = :r, status = 'invited', updated_at = now()
                WHERE tenant_id = :t AND user_id = :u AND status = 'removed'
                """)
                .param("r", role.dbValue()).param("t", principal.tenant()).param("u", user.id()).update();
        if (reactivated == 0) {
            try {
                jdbc.sql("INSERT INTO memberships (id, tenant_id, user_id, role, status) VALUES (:id, :t, :u, :r, 'invited')")
                        .param("id", id).param("t", principal.tenant()).param("u", user.id()).param("r", role.dbValue())
                        .update();
            } catch (DuplicateKeyException e) {
                throw Validation.invalid("email", "already_member");
            }
        }
        Member member = findByUser(principal, user.id());
        audit.record(principal, "membership.invited", "membership", member.id(), Map.of("role", role.dbValue()));
        return member;
    }

    @Transactional
    public Member changeRole(TenantPrincipal principal, UUID membershipId, Role newRole) {
        principal.require(Permission.MEMBERS_MANAGE);
        Member current = lockedGet(principal, membershipId);
        if (current.role() == newRole) {
            return current;
        }
        requireCanAssign(principal, newRole);
        requireCanAssign(principal, current.role());
        if (current.role() == Role.OWNER) {
            requireAnotherOwner(principal, membershipId);
        }
        jdbc.sql("UPDATE memberships SET role = :r, updated_at = now() WHERE id = :id AND tenant_id = :t")
                .param("r", newRole.dbValue()).param("id", membershipId).param("t", principal.tenant()).update();
        audit.record(principal, "membership.role_changed", "membership", membershipId,
                Map.of("from", current.role().dbValue(), "to", newRole.dbValue()));
        return get(principal, membershipId);
    }

    @Transactional
    public void remove(TenantPrincipal principal, UUID membershipId) {
        principal.require(Permission.MEMBERS_MANAGE);
        Member current = lockedGet(principal, membershipId);
        requireCanAssign(principal, current.role());
        if (current.role() == Role.OWNER) {
            requireAnotherOwner(principal, membershipId);
        }
        jdbc.sql("UPDATE memberships SET status = 'removed', updated_at = now() WHERE id = :id AND tenant_id = :t")
                .param("id", membershipId).param("t", principal.tenant()).update();
        audit.record(principal, "membership.removed", "membership", membershipId, Map.of());
    }

    private static void requireCanAssign(TenantPrincipal principal, Role role) {
        if (role == Role.OWNER && principal.role() != Role.OWNER) {
            throw new ApplicationException(ErrorCode.PERMISSION_DENIED, "Only an owner can manage the owner role");
        }
    }

    private void requireAnotherOwner(TenantPrincipal principal, UUID excludingMembership) {
        // Lock all owner rows so two concurrent demotions cannot both pass this check.
        long otherOwners = jdbc.sql("""
                SELECT id FROM memberships
                WHERE tenant_id = :t AND role = 'owner' AND status = 'active' AND id <> :id
                FOR UPDATE
                """)
                .param("t", principal.tenant()).param("id", excludingMembership).query().listOfRows().size();
        if (otherOwners == 0) {
            throw Validation.invalid("role", "last_owner");
        }
    }

    private Member lockedGet(TenantPrincipal principal, UUID membershipId) {
        jdbc.sql("SELECT id FROM memberships WHERE id = :id AND tenant_id = :t FOR UPDATE")
                .param("id", membershipId).param("t", principal.tenant()).query().listOfRows();
        return get(principal, membershipId);
    }

    public Member get(TenantPrincipal principal, UUID membershipId) {
        principal.require(Permission.MEMBERS_READ);
        return jdbc.sql(SELECT + " WHERE m.id = :id AND m.tenant_id = :t AND m.status <> 'removed'")
                .param("id", membershipId).param("t", principal.tenant()).query(MAPPER).optional()
                .orElseThrow(() -> ApplicationException.notFound("Member"));
    }

    private Member findByUser(TenantPrincipal principal, UUID userId) {
        return jdbc.sql(SELECT + " WHERE m.tenant_id = :t AND m.user_id = :u")
                .param("t", principal.tenant()).param("u", userId).query(MAPPER).single();
    }
}
