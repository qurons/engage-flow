package uz.engageflow.platform.event;

import java.time.Instant;
import java.util.Map;

/**
 * Validated input of {@code POST /v1/events} (API spec section 5). {@code eventId} is the client's
 * own event identifier; when absent the Idempotency-Key is the event's dedup key.
 */
public record EventRequest(String eventId, String eventName, String externalCustomerId, Instant occurredAt,
                           Map<String, Object> properties) {
}
