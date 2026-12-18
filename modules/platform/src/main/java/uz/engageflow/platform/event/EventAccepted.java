package uz.engageflow.platform.event;

import java.time.Instant;

/**
 * Result of event ingestion. {@code replayed} is true when the same Idempotency-Key was seen
 * before and the stored response is returned; {@code duplicate} when another request already
 * created an event with the same event_id.
 */
public record EventAccepted(String id, String eventKey, String status, Instant receivedAt, boolean duplicate,
                            boolean replayed) {

    public EventAccepted asReplay() {
        return new EventAccepted(id, eventKey, status, receivedAt, duplicate, true);
    }
}
