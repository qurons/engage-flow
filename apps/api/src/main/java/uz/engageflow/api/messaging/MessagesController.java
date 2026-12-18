package uz.engageflow.api.messaging;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.messaging.Channel;
import uz.engageflow.platform.messaging.Message;
import uz.engageflow.platform.messaging.MessageService;
import uz.engageflow.platform.messaging.MessageStatus;
import uz.engageflow.platform.messaging.MessageStore;
import uz.engageflow.platform.messaging.provider.ProviderAccountService;
import uz.engageflow.platform.support.Validation;

/**
 * Message status (FR-044): {@code GET /v1/messages/{id}} with attempts and history, and a filtered
 * list. Recipients are only ever returned masked.
 */
@RestController
public class MessagesController {

    private final MessageService messages;
    private final ProviderAccountService providerAccounts;

    public MessagesController(MessageService messages, ProviderAccountService providerAccounts) {
        this.messages = messages;
        this.providerAccounts = providerAccounts;
    }

    @GetMapping("/v1/messages/{id}")
    public ApiEnvelope.Success<Map<String, Object>> get(TenantPrincipal principal, @PathVariable String id) {
        MessageService.MessageDetails details = messages.get(principal, id);
        Map<String, Object> data = summary(details.message());
        data.put("attempts", details.attempts().stream().map(MessagesController::attempt).toList());
        data.put("history", details.history().stream().map(h -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("status", h.to().name());
            row.put("reason", h.reason());
            row.put("at", iso(h.at()));
            return row;
        }).toList());
        return ApiEnvelope.of(data);
    }

    @GetMapping("/v1/messages")
    public ApiEnvelope.Success<List<Map<String, Object>>> list(TenantPrincipal principal,
                                                                @RequestParam(required = false) String campaign_id,
                                                                @RequestParam(required = false) String customer_id,
                                                                @RequestParam(required = false) String status,
                                                                @RequestParam(required = false) String cursor,
                                                                @RequestParam(required = false) Integer limit) {
        MessageStatus parsedStatus = status == null ? null : Arrays.stream(MessageStatus.values())
                .filter(s -> s.name().equalsIgnoreCase(status)).findFirst()
                .orElseThrow(() -> Validation.invalid("status", "invalid_value"));
        return ApiEnvelope.page(messages.list(principal,
                campaign_id == null ? null : PublicIds.parse("cmp", campaign_id),
                customer_id == null ? null : PublicIds.parse("cus", customer_id),
                parsedStatus, cursor, Validation.limit(limit)), MessagesController::summary);
    }

    @GetMapping("/v1/provider-accounts")
    public ApiEnvelope.Success<List<Map<String, Object>>> providerAccounts(TenantPrincipal principal) {
        return ApiEnvelope.of(providerAccounts.list(principal).stream().map(a -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", PublicIds.format("pac", a.id()));
            row.put("channel", a.channel());
            row.put("provider", a.provider());
            row.put("display_name", a.displayName());
            row.put("status", a.status());
            row.put("platform_default", a.platformDefault());
            row.put("created_at", iso(a.createdAt()));
            return row;
        }).toList());
    }

    static Map<String, Object> summary(Message m) {
        boolean failed = m.status() == MessageStatus.FAILED_PERMANENT || m.status() == MessageStatus.REJECTED_POLICY
                || m.status() == MessageStatus.RETRY_SCHEDULED || m.status() == MessageStatus.DELIVERY_UNKNOWN
                || m.status() == MessageStatus.EXPIRED;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", m.publicId());
        data.put("campaign_id", m.campaignId() == null ? null : PublicIds.format("cmp", m.campaignId()));
        data.put("customer_id", PublicIds.format("cus", m.customerId()));
        data.put("event_id", m.eventId() == null ? null : PublicIds.format("evt", m.eventId()));
        data.put("channel", m.channel().dbValue());
        data.put("purpose", m.purpose().dbValue());
        data.put("status", m.status().name());
        data.put("recipient_masked", mask(m.channel(), m.recipient()));
        data.put("error_code", failed ? m.statusReason() : null);
        data.put("error_message", null);
        data.put("provider", m.provider());
        data.put("provider_message_id", m.providerMessageId());
        data.put("attempt_count", m.attemptCount());
        data.put("created_at", iso(m.createdAt()));
        data.put("updated_at", iso(m.updatedAt()));
        data.put("accepted_at", iso(m.acceptedAt()));
        data.put("delivered_at", iso(m.deliveredAt()));
        return data;
    }

    private static Map<String, Object> attempt(MessageStore.Attempt a) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("attempt", a.attemptNo());
        row.put("status", switch (a.outcome()) {
            case "accepted" -> MessageStatus.ACCEPTED_BY_PROVIDER.name();
            case "retryable_failure" -> MessageStatus.RETRY_SCHEDULED.name();
            case "permanent_failure" -> MessageStatus.FAILED_PERMANENT.name();
            case "unknown" -> MessageStatus.DELIVERY_UNKNOWN.name();
            default -> MessageStatus.PROCESSING.name();
        });
        row.put("provider", a.provider());
        row.put("provider_message_id", a.providerMessageId());
        row.put("error_code", a.errorCode());
        row.put("at", iso(a.finishedAt() != null ? a.finishedAt() : a.startedAt()));
        return row;
    }

    /** "+998901234567" -> "+99890*****67"; chat ids keep two digits at each end. */
    static String mask(Channel channel, String recipient) {
        if (recipient == null || recipient.isEmpty()) {
            return null;
        }
        int keepStart = channel == Channel.SMS ? Math.min(6, recipient.length() / 2) : Math.min(2, recipient.length() / 3);
        int keepEnd = Math.min(2, Math.max(0, recipient.length() - keepStart - 1));
        return recipient.substring(0, keepStart)
                + "*".repeat(recipient.length() - keepStart - keepEnd)
                + recipient.substring(recipient.length() - keepEnd);
    }

    private static String iso(Instant t) {
        return t == null ? null : t.toString();
    }
}
