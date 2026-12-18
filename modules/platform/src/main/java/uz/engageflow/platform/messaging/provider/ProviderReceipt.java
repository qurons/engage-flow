package uz.engageflow.platform.messaging.provider;

import java.time.Instant;

/**
 * One delivery receipt parsed from a provider webhook. {@code receiptKey} identifies the receipt
 * itself (provider's receipt id, or provider message id + status) and dedups webhook replays.
 */
public record ProviderReceipt(String receiptKey, String providerMessageId, Status status, String errorCode,
                              Instant occurredAt) {

    public enum Status {
        DELIVERED, FAILED, EXPIRED, UNKNOWN;

        public String dbValue() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }
}
