package uz.engageflow.api.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.apikey.ApiKeyService;

/**
 * Authenticates {@code Authorization: Bearer ef_live_...}. Invalid, revoked or expired keys get
 * 401 immediately. Other bearer tokens are left for the OIDC JWT filter.
 */
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    private final ApiKeyService apiKeys;
    private final ErrorWriter errors;

    public ApiKeyAuthenticationFilter(ApiKeyService apiKeys, ErrorWriter errors) {
        this.apiKeys = apiKeys;
        this.errors = errors;
    }

    static boolean isApiKey(String token) {
        return token != null && token.startsWith("ef_");
    }

    static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        return header.substring(7).trim();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = bearerToken(request);
        if (!isApiKey(token)) {
            chain.doFilter(request, response);
            return;
        }
        Optional<TenantPrincipal> principal = apiKeys.authenticate(token);
        if (principal.isEmpty()) {
            errors.write(response, ErrorCode.AUTHENTICATION_REQUIRED, "Invalid, expired or revoked API key");
            return;
        }
        SecurityContextHolder.getContext().setAuthentication(new ApiKeyAuthentication(principal.get()));
        request.setAttribute(AuthAttributes.PRINCIPAL, principal.get());
        request.setAttribute(AuthAttributes.TENANT_ID, principal.get().tenantId());
        chain.doFilter(request, response);
    }

    static final class ApiKeyAuthentication extends AbstractAuthenticationToken {

        private final TenantPrincipal principal;

        ApiKeyAuthentication(TenantPrincipal principal) {
            super(List.of(new SimpleGrantedAuthority("ROLE_API_KEY")));
            this.principal = principal;
            setAuthenticated(true);
        }

        @Override
        public Object getCredentials() {
            return "";
        }

        @Override
        public Object getPrincipal() {
            return principal;
        }
    }
}
