package uz.engageflow.platform.audit;

import java.time.Instant;
import java.util.UUID;

public record AuditEntry(UUID id, String actorType, UUID actorId, String action, String targetType, UUID targetId,
                         String requestId, java.util.Map<String, Object> metadata, Instant createdAt) {
}
