package uz.engageflow.platform.messaging;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Request to send one message, issued by campaigns, automations or transactional APIs.
 * {@code idempotencyKey} is unique per tenant (e.g. {@code campaign:<run>:<customer>}); a repeated
 * command returns the existing message instead of creating a second one (FR-046).
 *
 * @param recipient optional explicit address; when null the customer's phone (SMS) is used
 * @param expiresAt optional; a message still undispatched at this time becomes EXPIRED
 * @param notBefore optional earliest send time (scheduled campaigns); null = as soon as possible
 */
public record CreateMessageCommand(UUID tenantId, UUID customerId, Channel channel, MessagePurpose purpose,
                                   String body, String idempotencyKey, String recipient, UUID campaignId,
                                   UUID eventId, Instant expiresAt, Instant notBefore) {

    public CreateMessageCommand {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(purpose, "purpose");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    }

    public CreateMessageCommand(UUID tenantId, UUID customerId, Channel channel, MessagePurpose purpose, String body,
                                String idempotencyKey, String recipient, UUID campaignId, UUID eventId,
                                Instant expiresAt) {
        this(tenantId, customerId, channel, purpose, body, idempotencyKey, recipient, campaignId, eventId, expiresAt,
                null);
    }
}
