package uz.engageflow.platform.messaging;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Message state model (SRS section 4):
 * {@code CREATED -> VALIDATED -> POLICY_APPROVED -> QUEUED -> PROCESSING -> ACCEPTED_BY_PROVIDER -> DELIVERED}
 * with REJECTED_POLICY, FAILED_PERMANENT, RETRY_SCHEDULED, DELIVERY_UNKNOWN, EXPIRED and CANCELLED.
 *
 * <p>ACCEPTED_BY_PROVIDER is never shown as DELIVERED; only a delivery receipt (or a channel whose
 * submit response itself confirms delivery) moves a message to DELIVERED. A provider timeout goes
 * to DELIVERY_UNKNOWN, never back to the queue, because the send may have happened (FR-046).
 */
public enum MessageStatus {
    CREATED, VALIDATED, POLICY_APPROVED, QUEUED, PROCESSING, ACCEPTED_BY_PROVIDER, DELIVERED,
    REJECTED_POLICY, FAILED_PERMANENT, RETRY_SCHEDULED, DELIVERY_UNKNOWN, EXPIRED, CANCELLED;

    private static final Map<MessageStatus, Set<MessageStatus>> NEXT = Map.ofEntries(
            Map.entry(CREATED, EnumSet.of(VALIDATED, REJECTED_POLICY, CANCELLED)),
            Map.entry(VALIDATED, EnumSet.of(POLICY_APPROVED, REJECTED_POLICY, CANCELLED)),
            Map.entry(POLICY_APPROVED, EnumSet.of(QUEUED, CANCELLED)),
            Map.entry(QUEUED, EnumSet.of(PROCESSING, REJECTED_POLICY, EXPIRED, CANCELLED)),
            Map.entry(RETRY_SCHEDULED, EnumSet.of(PROCESSING, REJECTED_POLICY, EXPIRED, CANCELLED)),
            Map.entry(PROCESSING, EnumSet.of(ACCEPTED_BY_PROVIDER, RETRY_SCHEDULED, FAILED_PERMANENT,
                    DELIVERY_UNKNOWN, REJECTED_POLICY)),
            Map.entry(ACCEPTED_BY_PROVIDER, EnumSet.of(DELIVERED, FAILED_PERMANENT, DELIVERY_UNKNOWN)),
            Map.entry(DELIVERY_UNKNOWN, EnumSet.of(DELIVERED, FAILED_PERMANENT)),
            Map.entry(DELIVERED, EnumSet.noneOf(MessageStatus.class)),
            Map.entry(REJECTED_POLICY, EnumSet.noneOf(MessageStatus.class)),
            Map.entry(FAILED_PERMANENT, EnumSet.noneOf(MessageStatus.class)),
            Map.entry(EXPIRED, EnumSet.noneOf(MessageStatus.class)),
            Map.entry(CANCELLED, EnumSet.noneOf(MessageStatus.class)));

    public boolean canMoveTo(MessageStatus target) {
        return NEXT.get(this).contains(target);
    }

    public boolean isTerminal() {
        return NEXT.get(this).isEmpty();
    }

    /** Lower-case name used in API responses ("accepted_by_provider"). */
    public String apiValue() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
