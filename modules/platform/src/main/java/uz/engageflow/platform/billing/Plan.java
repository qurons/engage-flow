package uz.engageflow.platform.billing;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * A subscription plan. {@code limits} holds integer limits such as {@code messages_per_month} and
 * {@code recipients_per_campaign}; {@code rates} holds per-unit prices by usage type.
 */
public record Plan(UUID id, String code, String name, String currency, long monthlyFeeMinor,
                   Map<String, Long> limits, Map<String, Rate> rates) {

    public record Rate(long platformFeeMinor, long providerCostMinor) {
        public long totalMinor() {
            return platformFeeMinor + providerCostMinor;
        }
    }

    public Long limit(String key) {
        return limits.get(key);
    }

    public record Subscription(UUID id, Plan plan, String status, Instant periodStart, Instant periodEnd) {
    }
}
