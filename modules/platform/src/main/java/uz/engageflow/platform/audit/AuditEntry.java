package uz.engageflow.platform.audit;

import java.time.Instant;
import java.util.UUID;

public record AuditEntry(UUID id, String actorType, UUID actorId, String action, String targetType, UUID targetId,
                         String requestId, String metadataJson, Instant createdAt) {
}
