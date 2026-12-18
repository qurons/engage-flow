package uz.engageflow.platform.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.platform.channel.sms.SandboxSmsProvider;
import uz.engageflow.platform.messaging.provider.OutboundMessage;
import uz.engageflow.platform.messaging.provider.ProviderReceipt;
import uz.engageflow.platform.messaging.provider.ReceiptRequest;
import uz.engageflow.platform.messaging.provider.SubmissionResult.Outcome;

class SandboxSmsProviderTest {

    private final SandboxSmsProvider sms = new SandboxSmsProvider(JsonMapper.builder().build(), "hook-secret");

    private static OutboundMessage to(String phone) {
        return new OutboundMessage(UUID.randomUUID(), UUID.randomUUID(), 1, phone, "Kod: 1234", "msg_a-1");
    }

    @Test
    void scriptedOutcomes() {
        assertThat(sms.submit(to("+998901230001"), null).outcome()).isEqualTo(Outcome.PERMANENT);
        assertThat(sms.submit(to("+998901230002"), null).outcome()).isEqualTo(Outcome.RETRYABLE);
        assertThat(sms.submit(to("+998901230003"), null).outcome()).isEqualTo(Outcome.UNKNOWN);
        var ok = sms.submit(to("+998901234567"), null);
        assertThat(ok.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(ok.providerMessageId()).isEqualTo("sbx-msg_a-1");
    }

    private static ReceiptRequest signed(String body, String secret) {
        String sig = HexFormat.of().formatHex(SandboxSmsProvider.hmac(secret, body.getBytes(StandardCharsets.UTF_8)));
        return new ReceiptRequest(Map.of("x-sandbox-signature", List.of(sig)), body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void parsesSignedReceipts() {
        List<ProviderReceipt> r = sms.parseReceipts(signed(
                "{\"receipts\":[{\"receipt_id\":\"r1\",\"message_id\":\"sbx-1\",\"status\":\"delivered\"},"
                        + "{\"message_id\":\"sbx-2\",\"status\":\"undeliverable\",\"error_code\":\"absent\"}]}",
                "hook-secret"));
        assertThat(r).hasSize(2);
        assertThat(r.get(0).receiptKey()).isEqualTo("r1");
        assertThat(r.get(0).status()).isEqualTo(ProviderReceipt.Status.DELIVERED);
        assertThat(r.get(1).receiptKey()).isEqualTo("sbx-2:failed");
        assertThat(r.get(1).errorCode()).isEqualTo("absent");
    }

    @Test
    void rejectsWrongOrMissingSignature() {
        String body = "{\"message_id\":\"sbx-1\",\"status\":\"delivered\"}";
        assertThatThrownBy(() -> sms.parseReceipts(signed(body, "other")))
                .isInstanceOf(ApplicationException.class)
                .extracting(e -> ((ApplicationException) e).code()).isEqualTo(ErrorCode.AUTHENTICATION_REQUIRED);
        assertThatThrownBy(() -> sms.parseReceipts(new ReceiptRequest(Map.of(), body.getBytes())))
                .isInstanceOf(ApplicationException.class);
    }

    @Test
    void unconfiguredSecretRejectsEverything() {
        SandboxSmsProvider open = new SandboxSmsProvider(JsonMapper.builder().build(), "");
        assertThatThrownBy(() -> open.parseReceipts(signed("{}", "anything")))
                .isInstanceOf(ApplicationException.class);
    }
}
