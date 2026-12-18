package uz.engageflow.platform.messaging.provider;

import java.time.Duration;

/**
 * Classified outcome of one provider call (FR-045: only RETRYABLE is retried).
 * <ul>
 *   <li>ACCEPTED: provider took the message; {@code providerMessageId} identifies it.</li>
 *   <li>RETRYABLE: the provider certainly did not take it (connect refused, 429, 5xx before accept).</li>
 *   <li>PERMANENT: invalid recipient, blocked, rejected content; retrying cannot help.</li>
 *   <li>UNKNOWN: timeout or broken response after the request was sent; may or may not have been
 *       sent, so it goes to DELIVERY_UNKNOWN for reconciliation instead of being retried.</li>
 * </ul>
 * {@code errorDetail} must be safe to store: no credentials, tokens or recipient data.
 */
public record SubmissionResult(Outcome outcome, String providerMessageId, String errorCode, String errorDetail,
                               Duration retryAfter) {

    public enum Outcome { ACCEPTED, RETRYABLE, PERMANENT, UNKNOWN }

    public static SubmissionResult accepted(String providerMessageId) {
        return new SubmissionResult(Outcome.ACCEPTED, providerMessageId, null, null, null);
    }

    public static SubmissionResult retryable(String errorCode, String detail, Duration retryAfter) {
        return new SubmissionResult(Outcome.RETRYABLE, null, errorCode, detail, retryAfter);
    }

    public static SubmissionResult permanent(String errorCode, String detail) {
        return new SubmissionResult(Outcome.PERMANENT, null, errorCode, detail, null);
    }

    public static SubmissionResult unknown(String errorCode, String detail) {
        return new SubmissionResult(Outcome.UNKNOWN, null, errorCode, detail, null);
    }
}
