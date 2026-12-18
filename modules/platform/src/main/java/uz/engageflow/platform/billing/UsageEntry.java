package uz.engageflow.platform.billing;

import java.time.Instant;
import java.util.UUID;

/** One immutable ledger row: a single billable component of a usage source. */
public record UsageEntry(UUID id, String usageType, String component, long quantity, String unit, long amountMinor,
                         String currency, String sourceReference, UUID campaignId, Instant occurredAt,
                         Instant createdAt) {

    /** A billable fact reported by messaging, e.g. one SMS accepted by the provider. */
    public record Usage(String usageType, long quantity, String sourceReference, UUID campaignId, Instant occurredAt) {
    }
}
