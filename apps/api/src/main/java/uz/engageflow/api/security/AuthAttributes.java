package uz.engageflow.api.security;

/** Request attributes set once the caller and tenant are known. Other modules read these. */
public final class AuthAttributes {

    /** {@link uz.engageflow.kernel.TenantId} of the tenant the request acts in. */
    public static final String TENANT_ID = "engageflow.tenant_id";
    /** {@link uz.engageflow.platform.access.TenantPrincipal} for the request. */
    public static final String PRINCIPAL = "engageflow.principal";
    /** {@link SignedInUser} for dashboard (OIDC) requests. */
    public static final String USER = "engageflow.user";

    public static final String ORGANIZATION_HEADER = "X-Organization-Id";

    private AuthAttributes() {
    }
}
