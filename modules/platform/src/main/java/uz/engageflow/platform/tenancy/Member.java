package uz.engageflow.platform.tenancy;

import java.time.Instant;
import java.util.UUID;
import uz.engageflow.platform.access.Role;

public record Member(UUID id, UUID userId, String email, String displayName, Role role, String status,
                     Instant createdAt) {
}
