package uz.engageflow.platform.consent;

import java.time.Instant;
import java.util.UUID;

public record ConsentRecord(UUID id, UUID customerId, Channel channel, MessagePurpose purpose, Status status,
                            String source, String evidenceRef, Instant recordedAt, Instant createdAt) {

    public enum Status {
        GRANTED, REVOKED;

        public String dbValue() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }
}
