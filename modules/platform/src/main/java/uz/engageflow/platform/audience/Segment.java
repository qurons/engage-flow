package uz.engageflow.platform.audience;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record Segment(UUID id, String name, Map<String, Object> definition, int version, String status,
                      Instant createdAt, Instant updatedAt) {
}
