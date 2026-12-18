package uz.engageflow.platform.messaging;

import java.util.UUID;
import org.springframework.stereotype.Component;
import uz.engageflow.kernel.TenantId;
import uz.engageflow.platform.consent.ConsentService;

/**
 * Dispatch policy backed by the consent module: latest consent record per customer, channel and
 * purpose plus the tenant suppression list (ConsentService.evaluate is the single policy point).
 */
@Component
public class ConsentDispatchPolicy implements DispatchPolicy {

    private final ConsentService consent;

    public ConsentDispatchPolicy(ConsentService consent) {
        this.consent = consent;
    }

    @Override
    public PolicyDecision evaluate(UUID tenantId, UUID customerId, Channel channel, MessagePurpose purpose) {
        var decision = consent.evaluate(new TenantId(tenantId), customerId,
                uz.engageflow.platform.consent.Channel.valueOf(channel.name()),
                uz.engageflow.platform.consent.MessagePurpose.valueOf(purpose.name()));
        return decision.allowed() ? PolicyDecision.allow() : PolicyDecision.deny(decision.reason());
    }
}
