package uz.engageflow.platform.webhook;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record WebhookEndpoint(UUID id, String url, String description, List<String> eventTypes, String status,
                              Instant createdAt, Instant updatedAt) {

    /** Returned once on create and on rotation; the secret is never readable again. */
    public record WithSecret(WebhookEndpoint endpoint, String secret) {
    }

    public record Delivery(UUID id, UUID endpointId, UUID eventId, String eventType, String status, int attempts,
                           Instant nextAttemptAt, Integer lastStatusCode, String lastError, Instant deliveredAt,
                           Instant createdAt) {
    }

    public record Attempt(int attemptNo, Integer statusCode, String error, int durationMs, Instant attemptedAt) {
    }
}
