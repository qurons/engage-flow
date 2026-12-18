package uz.engageflow.platform.campaign;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Campaign(UUID id, String name, String channel, String purpose, UUID templateId, UUID segmentId,
                       String status, Instant scheduledAt, Instant launchedAt, UUID launchedBy, Instant createdAt,
                       Instant updatedAt) {

    /** The immutable audience snapshot of a launch; its id is the campaign execution id. */
    public record Execution(UUID id, UUID campaignId, UUID templateVersionId, int segmentVersion, int recipientCount,
                            long estimatedUnits, long estimatedAmountMinor, String currency, Instant dispatchAt,
                            Instant createdAt) {
    }

    public record WithExecution(Campaign campaign, Execution execution) {
    }

    public record Preview(long matched, long noAddress, long suppressed, long noConsent, long eligible,
                          List<Sample> samples, Estimate estimate, QuotaCheck quota) {
    }

    /** A rendered sample; the recipient address is masked (security doc: data minimization). */
    public record Sample(UUID customerId, String recipientMasked, String locale, String text,
                         List<String> missingVariables, Integer smsSegments) {
    }

    /** Cost estimate: units are SMS segments or Telegram messages. */
    public record Estimate(long units, String unit, long providerCostMinor, long platformFeeMinor, long totalMinor,
                           String currency) {
    }

    public record QuotaCheck(boolean allowed, String reason, long messagesUsed, Long messagesLimit,
                             Long recipientsPerCampaignLimit) {
    }
}
