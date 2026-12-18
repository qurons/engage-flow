package uz.engageflow.platform.messaging.provider;

import java.util.List;
import java.util.Map;

/** Raw inbound webhook, framework-neutral. Header names are lower-case. */
public record ReceiptRequest(Map<String, List<String>> headers, byte[] body) {

    public String header(String name) {
        List<String> values = headers.get(name.toLowerCase(java.util.Locale.ROOT));
        return values == null || values.isEmpty() ? null : values.getFirst();
    }
}
