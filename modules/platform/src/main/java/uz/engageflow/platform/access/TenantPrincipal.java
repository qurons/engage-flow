package uz.engageflow.platform.access;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.kernel.TenantId;

/**
 * The authenticated actor acting inside exactly one tenant. Every tenant-scoped service call takes
 * one; the tenant comes from the API key or a verified membership, never from request data.
 *
 * @param role the member's role; null for API keys
 */
public record TenantPrincipal(TenantId tenantId, ActorType actorType, UUID actorId, Role role,
                              Set<Permission> permissions) {

    public TenantPrincipal {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(actorType, "actorType");
        permissions = Set.copyOf(permissions);
    }

    public static TenantPrincipal member(TenantId tenantId, UUID userId, Role role) {
        return new TenantPrincipal(tenantId, ActorType.USER, userId, role, role.permissions());
    }

    public static TenantPrincipal apiKey(TenantId tenantId, UUID keyId, Set<Permission> permissions) {
        return new TenantPrincipal(tenantId, ActorType.API_KEY, keyId, null, permissions);
    }

    public boolean has(Permission permission) {
        return permissions.contains(permission);
    }

    public void require(Permission permission) {
        if (!has(permission)) {
            throw new ApplicationException(ErrorCode.PERMISSION_DENIED, "Missing permission " + permission.name());
        }
    }

    public UUID tenant() {
        return tenantId.value();
    }
}
