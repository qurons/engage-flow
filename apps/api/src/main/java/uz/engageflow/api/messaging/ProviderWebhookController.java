package uz.engageflow.api.messaging;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.platform.messaging.ReceiptService;
import uz.engageflow.platform.messaging.provider.ReceiptRequest;

/**
 * Provider delivery-receipt ingress. Outside /v1 because callers are providers, not API-key
 * clients: each adapter authenticates its own webhook (signature / shared secret) on the raw body.
 */
@RestController
public class ProviderWebhookController {

    private final ReceiptService receipts;

    public ProviderWebhookController(ReceiptService receipts) {
        this.receipts = receipts;
    }

    @PostMapping("/webhooks/providers/{provider}")
    public ApiEnvelope.Success<ReceiptService.IngestResult> receive(HttpServletRequest http,
                                                                    @PathVariable String provider,
                                                                    @RequestBody(required = false) byte[] body) {
        Map<String, List<String>> headers = new HashMap<>();
        for (String name : Collections.list(http.getHeaderNames())) {
            headers.put(name.toLowerCase(Locale.ROOT), Collections.list(http.getHeaders(name)));
        }
        return ApiEnvelope.of(receipts.ingest(provider, new ReceiptRequest(headers, body == null ? new byte[0] : body)));
    }
}
