package uz.engageflow.kernel;

import java.util.Objects;
import java.util.UUID;

/**
 * Internal tenant (organization) identifier. Always derived from the authenticated
 * principal or API key, never from a client-supplied request body.
 */
public record TenantId(UUID value) {
    public TenantId {
        Objects.requireNonNull(value, "value");
    }

    public static TenantId of(String value) {
        return new TenantId(UUID.fromString(value));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
