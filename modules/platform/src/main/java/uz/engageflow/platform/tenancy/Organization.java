package uz.engageflow.platform.tenancy;

import java.time.Instant;
import java.util.UUID;
import uz.engageflow.platform.access.Role;

public record Organization(UUID id, String name, String slug, String status, String countryCode, Instant createdAt) {

    /** An organization as seen by one of its members. */
    public record WithRole(Organization organization, Role role) {
    }
}
