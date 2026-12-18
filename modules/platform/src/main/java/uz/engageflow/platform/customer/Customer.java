package uz.engageflow.platform.customer;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record Customer(UUID id, String externalId, String phoneE164, String locale, Map<String, Object> attributes,
                       List<String> tags, Instant createdAt, Instant updatedAt) {
}
