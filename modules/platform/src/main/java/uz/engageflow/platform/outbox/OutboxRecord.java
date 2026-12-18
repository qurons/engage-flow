package uz.engageflow.platform.outbox;

import java.time.Instant;
import java.util.UUID;

/** One claimed outbox row handed to an {@link OutboxHandler}. */
public record OutboxRecord(UUID id, UUID tenantId, String aggregateType, UUID aggregateId, String eventType,
                           String payloadJson, String correlationId, int attempts, Instant createdAt) {
}
