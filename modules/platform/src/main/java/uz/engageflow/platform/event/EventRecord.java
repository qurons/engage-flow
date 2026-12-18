package uz.engageflow.platform.event;

import java.time.Instant;
import java.util.UUID;

/** A stored event as returned by the events list. */
public record EventRecord(UUID id, String eventKey, String eventName, UUID customerId, String externalCustomerId,
                          Instant occurredAt, Instant receivedAt, String propertiesJson) {
}
