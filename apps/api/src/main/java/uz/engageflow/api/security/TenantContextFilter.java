package uz.engageflow.api.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.identity.User;
import uz.engageflow.platform.identity.UserService;
import uz.engageflow.platform.tenancy.OrganizationService;

/**
 * For dashboard (OIDC) requests: maps the token to a local user and, when the request names an
 * organization in {@code X-Organization-Id}, verifies membership and sets the tenant principal.
 * The header only selects among the user's own organizations; it never grants access by itself.
 */
public class TenantContextFilter extends OncePerRequestFilter {

    private final UserService users;
    private final OrganizationService organizations;
    private final ErrorWriter errors;

    public TenantContextFilter(UserService users, OrganizationService organizations, ErrorWriter errors) {
        this.users = users;
        this.organizations = organizations;
        this.errors = errors;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken jwt)) {
            chain.doFilter(request, response);
            return;
        }
        try {
            String email = Boolean.FALSE.equals(jwt.getToken().getClaimAsBoolean("email_verified"))
                    ? null
                    : jwt.getToken().getClaimAsString("email");
            User user = users.resolveSignedIn(jwt.getToken().getSubject(), email, jwt.getToken().getClaimAsString("name"));
            request.setAttribute(AuthAttributes.USER, new SignedInUser(user.id(), user.email()));
            String orgHeader = request.getHeader(AuthAttributes.ORGANIZATION_HEADER);
            if (orgHeader != null && !orgHeader.isBlank()) {
                UUID orgId = PublicIds.parse("org", orgHeader.trim());
                TenantPrincipal principal = organizations.principalFor(user.id(), orgId);
                request.setAttribute(AuthAttributes.PRINCIPAL, principal);
                request.setAttribute(AuthAttributes.TENANT_ID, principal.tenantId());
            }
        } catch (ApplicationException e) {
            errors.write(response, e.code() == uz.engageflow.kernel.ErrorCode.RESOURCE_NOT_FOUND
                    ? new ApplicationException(uz.engageflow.kernel.ErrorCode.TENANT_NOT_FOUND, "Organization not found")
                    : e);
            return;
        }
        chain.doFilter(request, response);
    }
}
