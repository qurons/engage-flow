package uz.engageflow.platform.messaging.campaign;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.kernel.TenantId;
import uz.engageflow.platform.billing.BillingService;
import uz.engageflow.platform.billing.UsageEntry;
import uz.engageflow.platform.messaging.Channel;
import uz.engageflow.platform.messaging.Message;
import uz.engageflow.platform.messaging.MessageStatus;
import uz.engageflow.platform.messaging.MessageStore;
import uz.engageflow.platform.outbox.OutboxHandler;
import uz.engageflow.platform.outbox.OutboxRecord;
import uz.engageflow.platform.template.SmsSegments;
import uz.engageflow.platform.webhook.WebhookService;

/**
 * Side effects of {@code message.status_changed}:
 * <ul>
 *   <li>ACCEPTED_BY_PROVIDER: one usage-ledger entry per message (SMS segments or one Telegram
 *       message; the ledger is idempotent per message id) and webhook {@code message.accepted};</li>
 *   <li>DELIVERED: webhook {@code message.delivered};</li>
 *   <li>FAILED_PERMANENT / REJECTED_POLICY / EXPIRED: webhook {@code message.failed};</li>
 *   <li>campaign messages: campaign status refresh (running / completed).</li>
 * </ul>
 * Billing reads the immutable status event, not the mutable message row's later state (SDD 4).
 */
@Component
public class MessageEffectsHandler implements OutboxHandler {

    private final JsonMapper json;
    private final MessageStore store;
    private final BillingService billing;
    private final WebhookService webhooks;
    private final CampaignDispatcher campaigns;

    public MessageEffectsHandler(JsonMapper json, MessageStore store, BillingService billing, WebhookService webhooks,
                                 CampaignDispatcher campaigns) {
        this.json = json;
        this.store = store;
        this.billing = billing;
        this.webhooks = webhooks;
        this.campaigns = campaigns;
    }

    @Override
    public String eventType() {
        return MessageStore.OUTBOX_STATUS_CHANGED;
    }

    @Override
    public void handle(OutboxRecord record) {
        Map<String, Object> p = json.readValue(record.payloadJson(), new TypeReference<Map<String, Object>>() {
        });
        UUID messageId = PublicIds.parse("msg", (String) p.get("message_id"));
        MessageStatus status = MessageStatus.valueOf(((String) p.get("status")).toUpperCase(java.util.Locale.ROOT));
        Instant at = Instant.parse((String) p.get("occurred_at"));
        Message m = store.find(record.tenantId(), messageId).orElse(null);
        if (m == null) {
            return;
        }
        TenantId tenant = new TenantId(record.tenantId());
        String webhookType = switch (status) {
            case ACCEPTED_BY_PROVIDER -> {
                bill(tenant, m, at);
                yield "message.accepted";
            }
            case DELIVERED -> "message.delivered";
            case FAILED_PERMANENT, REJECTED_POLICY, EXPIRED -> "message.failed";
            default -> null;
        };
        if (webhookType != null) {
            webhooks.publish(tenant, webhookType, webhookData(m, status, (String) p.get("reason"), at));
        }
        if (m.campaignId() != null && status != MessageStatus.CREATED) {
            campaigns.refreshCampaign(record.tenantId(), m.campaignId());
        }
    }

    private void bill(TenantId tenant, Message m, Instant at) {
        UsageEntry.Usage usage = m.channel() == Channel.SMS
                ? new UsageEntry.Usage(BillingService.SMS_SEGMENT, SmsSegments.count(m.body()).segments(),
                m.id().toString(), m.campaignId(), at)
                : new UsageEntry.Usage(BillingService.TELEGRAM_MESSAGE, 1, m.id().toString(), m.campaignId(), at);
        billing.record(tenant, usage);
    }

    private static Map<String, Object> webhookData(Message m, MessageStatus status, String reason, Instant at) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message_id", m.publicId());
        data.put("campaign_id", m.campaignId() == null ? null : PublicIds.format("cmp", m.campaignId()));
        data.put("customer_id", PublicIds.format("cus", m.customerId()));
        data.put("channel", m.channel().dbValue());
        data.put("status", status.name());
        data.put("reason", reason);
        data.put("occurred_at", at.toString());
        return data;
    }
}
