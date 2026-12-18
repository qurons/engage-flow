package uz.engageflow.platform.messaging;

import java.time.Instant;
import java.util.UUID;

/** Persistent message row. {@code recipient} is personal data: never log it or put it in errors. */
public record Message(UUID id, UUID tenantId, UUID customerId, UUID campaignId, UUID eventId, Channel channel,
                      MessagePurpose purpose, MessageStatus status, String statusReason, String recipient,
                      String body, UUID providerAccountId, String provider, String providerMessageId,
                      int attemptCount, Instant nextAttemptAt, Instant expiresAt, Instant acceptedAt,
                      Instant deliveredAt, String correlationId, Instant createdAt, Instant updatedAt) {

    public String publicId() {
        return uz.engageflow.kernel.PublicIds.format("msg", id);
    }
}
