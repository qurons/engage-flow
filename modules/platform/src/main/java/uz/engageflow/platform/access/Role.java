package uz.engageflow.platform.access;

import static uz.engageflow.platform.access.Permission.*;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ApplicationException.FieldIssue;
import uz.engageflow.kernel.ErrorCode;

/** Organization roles (TZ section 3) and their permission matrix. */
public enum Role {
    OWNER(EnumSet.allOf(Permission.class)),
    ADMIN(EnumSet.allOf(Permission.class)),
    DEVELOPER(EnumSet.of(MEMBERS_READ, API_KEYS_MANAGE, CUSTOMERS_READ, CUSTOMERS_WRITE, CONSENT_WRITE, EVENTS_WRITE,
            TEMPLATES_READ, SEGMENTS_READ, CAMPAIGNS_READ, BILLING_READ, WEBHOOKS_MANAGE, MESSAGES_READ)),
    MARKETER(EnumSet.of(MEMBERS_READ, CUSTOMERS_READ, CUSTOMERS_WRITE, CONSENT_WRITE,
            TEMPLATES_READ, TEMPLATES_WRITE, SEGMENTS_READ, SEGMENTS_WRITE,
            CAMPAIGNS_READ, CAMPAIGNS_WRITE, CAMPAIGNS_LAUNCH, BILLING_READ, MESSAGES_READ)),
    ANALYST(EnumSet.of(MEMBERS_READ, CUSTOMERS_READ, TEMPLATES_READ, SEGMENTS_READ, CAMPAIGNS_READ, BILLING_READ,
            MESSAGES_READ)),
    READ_ONLY(EnumSet.of(CUSTOMERS_READ, TEMPLATES_READ, SEGMENTS_READ, CAMPAIGNS_READ));

    private final Set<Permission> permissions;

    Role(Set<Permission> permissions) {
        this.permissions = Set.copyOf(permissions);
    }

    public Set<Permission> permissions() {
        return permissions;
    }

    public String dbValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Role fromDb(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }

    public static Role parse(String value, String field) {
        return Arrays.stream(values())
                .filter(r -> r.dbValue().equals(value))
                .findFirst()
                .orElseThrow(() -> new ApplicationException(ErrorCode.VALIDATION_ERROR, "Request validation failed",
                        java.util.List.of(new FieldIssue(field, "invalid_value"))));
    }
}
