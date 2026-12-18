package uz.engageflow.platform.access;

import java.util.Arrays;
import java.util.Optional;

/**
 * Fine-grained permissions checked by application services (UI hiding is not a control, TZ section 3).
 * Permissions with an API-key scope can be granted to API keys; the rest are dashboard-only.
 */
public enum Permission {
    ORGANIZATION_MANAGE(null),
    MEMBERS_READ(null),
    MEMBERS_MANAGE(null),
    API_KEYS_MANAGE(null),
    AUDIT_READ(null),
    CUSTOMERS_READ("customers:read"),
    CUSTOMERS_WRITE("customers:write"),
    CONSENT_WRITE("consent:write"),
    EVENTS_WRITE("events:write"),
    MESSAGES_READ("messages:read"),
    TEMPLATES_READ("templates:read"),
    TEMPLATES_WRITE("templates:write"),
    SEGMENTS_READ("segments:read"),
    SEGMENTS_WRITE("segments:write"),
    CAMPAIGNS_READ("campaigns:read"),
    CAMPAIGNS_WRITE("campaigns:write"),
    CAMPAIGNS_LAUNCH(null),
    BILLING_READ("usage:read"),
    WEBHOOKS_MANAGE("webhooks:manage");

    private final String scope;

    Permission(String scope) {
        this.scope = scope;
    }

    /** API-key scope name, empty if this permission can never be granted to an API key. */
    public Optional<String> scope() {
        return Optional.ofNullable(scope);
    }

    public static Optional<Permission> fromScope(String scope) {
        return Arrays.stream(values()).filter(p -> p.scope != null && p.scope.equals(scope)).findFirst();
    }
}
