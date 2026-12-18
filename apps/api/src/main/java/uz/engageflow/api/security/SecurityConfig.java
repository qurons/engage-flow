package uz.engageflow.api.security;

import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.platform.apikey.ApiKeyService;
import uz.engageflow.platform.identity.UserService;
import uz.engageflow.platform.tenancy.OrganizationService;

/**
 * Stateless bearer-token security. Two credential types:
 * <ul>
 *   <li>API keys ({@code ef_live_...}) for server-to-server calls; the key fixes the tenant.</li>
 *   <li>OIDC access tokens (JWT) for the dashboard; tenant chosen by X-Organization-Id + membership.</li>
 * </ul>
 * No cookies are used, so CSRF protection is not applicable.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http, ApiKeyService apiKeys, UserService users,
                            OrganizationService organizations, ErrorWriter errors) throws Exception {
        DefaultBearerTokenResolver defaultResolver = new DefaultBearerTokenResolver();
        BearerTokenResolver jwtOnly = request -> {
            String token = defaultResolver.resolve(request);
            return ApiKeyAuthenticationFilter.isApiKey(token) ? null : token;
        };
        http
                .csrf(csrf -> csrf.disable())
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .logout(l -> l.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        // Provider receipt webhooks authenticate per adapter (signature on the raw body).
                        .requestMatchers("/webhooks/providers/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o
                        .bearerTokenResolver(jwtOnly)
                        .jwt(j -> { })
                        .authenticationEntryPoint((req, res, ex) ->
                                errors.write(res, ErrorCode.AUTHENTICATION_REQUIRED, "Authentication required")))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) ->
                                errors.write(res, ErrorCode.AUTHENTICATION_REQUIRED, "Authentication required"))
                        .accessDeniedHandler((req, res, ex) ->
                                errors.write(res, ErrorCode.PERMISSION_DENIED, "Permission denied")))
                .addFilterBefore(new ApiKeyAuthenticationFilter(apiKeys, errors), BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new TenantContextFilter(users, organizations, errors), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    /**
     * JWT decoder for the configured OIDC issuer (keys fetched lazily from its JWKS). Without an
     * issuer every JWT is rejected, so the API runs in API-key-only mode.
     */
    @Bean
    JwtDecoder jwtDecoder(@Value("${engageflow.auth.oidc.issuer-uri:}") String issuer,
                          @Value("${engageflow.auth.oidc.audience:}") String audience) {
        if (issuer.isBlank()) {
            return token -> {
                throw new BadJwtException("OIDC sign-in is not configured");
            };
        }
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).build();
        List<OAuth2TokenValidator<Jwt>> validators = new ArrayList<>();
        validators.add(JwtValidators.createDefaultWithIssuer(issuer));
        if (!audience.isBlank()) {
            validators.add(new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains(audience)));
        }
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
        return decoder;
    }
}
