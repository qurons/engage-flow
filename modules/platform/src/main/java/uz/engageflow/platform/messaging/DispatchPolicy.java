package uz.engageflow.platform.messaging;

import java.util.UUID;

/**
 * Consent / suppression gate evaluated when a message is created and again right before it is
 * handed to a provider (FR-014, SRS acceptance: revoked consent is suppressed at dispatch time).
 */
public interface DispatchPolicy {

    PolicyDecision evaluate(UUID tenantId, UUID customerId, Channel channel, MessagePurpose purpose);
}
