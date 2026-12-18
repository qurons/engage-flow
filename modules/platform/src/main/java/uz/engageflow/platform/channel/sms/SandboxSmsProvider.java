package uz.engageflow.platform.channel.sms;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.platform.messaging.Channel;
import uz.engageflow.platform.messaging.provider.ChannelProvider;
import uz.engageflow.platform.messaging.provider.DeliveryConfirmation;
import uz.engageflow.platform.messaging.provider.OutboundMessage;
import uz.engageflow.platform.messaging.provider.ProviderAccount;
import uz.engageflow.platform.messaging.provider.ProviderReceipt;
import uz.engageflow.platform.messaging.provider.ReceiptRequest;
import uz.engageflow.platform.messaging.provider.SubmissionResult;
import uz.engageflow.platform.support.Validation;

/**
 * Sandbox SMS provider used until the first real SMS contract is chosen (TZ section 9). It sends
 * nothing; the recipient's last four digits pick a scripted outcome so every path can be exercised:
 * <ul>
 *   <li>...0001 permanent failure (invalid_number)</li>
 *   <li>...0002 retryable failure (provider_throttled)</li>
 *   <li>...0003 unknown outcome (timeout)</li>
 *   <li>anything else: accepted, provider id {@code sbx-<client reference>}</li>
 * </ul>
 * Receipts are posted to {@code /webhooks/providers/sandbox_sms} with header
 * {@code X-Sandbox-Signature: hex(HMAC-SHA256(webhook secret, raw body))}. A real provider adapter
 * implements the same {@link ChannelProvider} contract.
 */
@Component
@ConditionalOnProperty(name = "engageflow.channels.sandbox-sms.enabled", havingValue = "true", matchIfMissing = true)
public class SandboxSmsProvider implements ChannelProvider {

    public static final String NAME = "sandbox_sms";
    public static final String SIGNATURE_HEADER = "X-Sandbox-Signature";

    private final JsonMapper json;
    private final String webhookSecret;

    public SandboxSmsProvider(JsonMapper json,
                              @Value("${engageflow.channels.sandbox-sms.webhook-secret:}") String webhookSecret) {
        this.json = json;
        this.webhookSecret = webhookSecret;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Channel channel() {
        return Channel.SMS;
    }

    @Override
    public DeliveryConfirmation deliveryConfirmation() {
        return DeliveryConfirmation.VIA_RECEIPT;
    }

    @Override
    public SubmissionResult submit(OutboundMessage message, ProviderAccount account) {
        String r = message.recipient();
        if (r.endsWith("0001")) {
            return SubmissionResult.permanent("invalid_number", "sandbox: number rejected");
        }
        if (r.endsWith("0002")) {
            return SubmissionResult.retryable("provider_throttled", "sandbox: throttled", Duration.ofSeconds(1));
        }
        if (r.endsWith("0003")) {
            return SubmissionResult.unknown("timeout", "sandbox: no response");
        }
        return SubmissionResult.accepted("sbx-" + message.clientReference());
    }

    @Override
    public List<ProviderReceipt> parseReceipts(ReceiptRequest request) {
        verify(request);
        JsonNode root;
        try {
            root = json.readTree(request.body());
        } catch (RuntimeException e) {
            throw Validation.invalid("body", "invalid_json");
        }
        JsonNode items = root.has("receipts") ? root.get("receipts") : root;
        List<JsonNode> list = new ArrayList<>();
        if (items.isArray()) {
            items.forEach(list::add);
        } else {
            list.add(items);
        }
        List<ProviderReceipt> out = new ArrayList<>();
        for (JsonNode n : list) {
            String pmid = text(n, "message_id");
            String status = text(n, "status");
            if (pmid == null || status == null) {
                throw Validation.invalid("receipts", "message_id_and_status_required");
            }
            ProviderReceipt.Status parsed = switch (status.toLowerCase(Locale.ROOT)) {
                case "delivered" -> ProviderReceipt.Status.DELIVERED;
                case "failed", "undeliverable", "rejected" -> ProviderReceipt.Status.FAILED;
                case "expired" -> ProviderReceipt.Status.EXPIRED;
                default -> ProviderReceipt.Status.UNKNOWN;
            };
            String receiptId = text(n, "receipt_id");
            String occurred = text(n, "occurred_at");
            Instant occurredAt;
            try {
                occurredAt = occurred == null ? null : Instant.parse(occurred);
            } catch (RuntimeException e) {
                throw Validation.invalid("occurred_at", "invalid_format");
            }
            out.add(new ProviderReceipt(receiptId != null ? receiptId : pmid + ":" + parsed.dbValue(), pmid, parsed,
                    text(n, "error_code"), occurredAt));
        }
        return out;
    }

    private void verify(ReceiptRequest request) {
        String given = request.header(SIGNATURE_HEADER);
        if (webhookSecret.isBlank() || given == null) {
            throw new ApplicationException(ErrorCode.AUTHENTICATION_REQUIRED, "Invalid webhook signature");
        }
        byte[] expected = hmac(webhookSecret, request.body());
        byte[] provided;
        try {
            provided = HexFormat.of().parseHex(given.trim().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApplicationException(ErrorCode.AUTHENTICATION_REQUIRED, "Invalid webhook signature");
        }
        if (!MessageDigest.isEqual(expected, provided)) {
            throw new ApplicationException(ErrorCode.AUTHENTICATION_REQUIRED, "Invalid webhook signature");
        }
    }

    public static byte[] hmac(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(body);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asString();
    }
}
