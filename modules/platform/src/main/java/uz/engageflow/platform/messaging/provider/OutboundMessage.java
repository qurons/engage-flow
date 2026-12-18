package uz.engageflow.platform.messaging.provider;

import java.util.UUID;

/**
 * What an adapter needs to submit one message. {@code clientReference} is stable across retries
 * of the same message (message id + attempt) so providers that dedupe by reference can do so.
 */
public record OutboundMessage(UUID messageId, UUID tenantId, int attemptNo, String recipient, String body,
                              String clientReference) {
}
