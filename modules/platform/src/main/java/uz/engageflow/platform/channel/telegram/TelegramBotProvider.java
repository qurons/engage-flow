package uz.engageflow.platform.channel.telegram;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.platform.messaging.Channel;
import uz.engageflow.platform.messaging.provider.ChannelProvider;
import uz.engageflow.platform.messaging.provider.DeliveryConfirmation;
import uz.engageflow.platform.messaging.provider.OutboundMessage;
import uz.engageflow.platform.messaging.provider.ProviderAccount;
import uz.engageflow.platform.messaging.provider.SecretResolver;
import uz.engageflow.platform.messaging.provider.SubmissionResult;

/**
 * Telegram Bot API adapter ({@code sendMessage}). The recipient is the customer's chat id. Telegram
 * has no delivery receipts; a successful sendMessage means the message is in the chat, so the
 * channel confirms delivery on submit. Classification:
 * <ul>
 *   <li>200 ok -> accepted, provider id {@code <chat_id>:<message_id>}</li>
 *   <li>429 -> retryable, honouring parameters.retry_after; 5xx and 401 (token problem) -> retryable</li>
 *   <li>400 / 403 / 404 -> permanent (chat not found, bot blocked by user, ...)</li>
 *   <li>connect failure -> retryable (nothing was sent); read timeout -> unknown (may have been sent)</li>
 * </ul>
 * The bot token comes from the provider account's secret_ref, else
 * {@code engageflow.channels.telegram.bot-token}; it is part of the URL, so URLs are never logged.
 */
@Component
public class TelegramBotProvider implements ChannelProvider {

    public static final String NAME = "telegram_bot";

    private final JsonMapper json;
    private final SecretResolver secrets;
    private final String baseUrl;
    private final String defaultToken;
    private final Duration requestTimeout;
    private final HttpClient http;

    public TelegramBotProvider(JsonMapper json, SecretResolver secrets,
                               @Value("${engageflow.channels.telegram.api-base-url:https://api.telegram.org}") String baseUrl,
                               @Value("${engageflow.channels.telegram.bot-token:}") String defaultToken,
                               @Value("${engageflow.channels.telegram.connect-timeout:PT5S}") Duration connectTimeout,
                               @Value("${engageflow.channels.telegram.request-timeout:PT15S}") Duration requestTimeout) {
        this.json = json;
        this.secrets = secrets;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.defaultToken = defaultToken;
        this.requestTimeout = requestTimeout;
        this.http = HttpClient.newBuilder().connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Channel channel() {
        return Channel.TELEGRAM;
    }

    @Override
    public DeliveryConfirmation deliveryConfirmation() {
        return DeliveryConfirmation.ON_SUBMIT;
    }

    @Override
    public SubmissionResult submit(OutboundMessage message, ProviderAccount account) {
        Optional<String> token = Optional.ofNullable(account).map(ProviderAccount::secretRef).flatMap(secrets::resolve)
                .or(() -> defaultToken.isBlank() ? Optional.empty() : Optional.of(defaultToken));
        if (token.isEmpty()) {
            return SubmissionResult.retryable("provider_not_configured", "telegram bot token missing", null);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", message.recipient());
        body.put("text", message.body());
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/bot" + token.get() + "/sendMessage"))
                .timeout(requestTimeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (HttpConnectTimeoutException | ConnectException e) {
            return SubmissionResult.retryable("provider_unreachable", e.getClass().getSimpleName(), null);
        } catch (HttpTimeoutException e) {
            return SubmissionResult.unknown("timeout", "no response within " + requestTimeout);
        } catch (IOException e) {
            return SubmissionResult.unknown("io_error", e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return SubmissionResult.unknown("interrupted", null);
        }
        return classify(response.statusCode(), response.body(), message.recipient());
    }

    SubmissionResult classify(int status, String responseBody, String chatId) {
        JsonNode root = null;
        try {
            root = json.readTree(responseBody == null ? "" : responseBody);
        } catch (RuntimeException ignored) {
            // Non-JSON body (e.g. proxy error page): classified by status only.
        }
        String description = root != null && root.hasNonNull("description") ? root.get("description").asString() : null;
        String safeDetail = description == null ? "http " + status : truncate(description);
        if (status == 200 && root != null && root.path("ok").asBoolean(false)) {
            JsonNode id = root.path("result").path("message_id");
            if (id.isMissingNode() || id.isNull()) {
                return SubmissionResult.unknown("malformed_response", "missing message_id");
            }
            return SubmissionResult.accepted(chatId + ":" + id.asString());
        }
        if (status == 429) {
            long retryAfter = root == null ? 0 : root.path("parameters").path("retry_after").asLong(0);
            return SubmissionResult.retryable("rate_limited", safeDetail,
                    retryAfter > 0 ? Duration.ofSeconds(retryAfter) : null);
        }
        if (status >= 500) {
            return SubmissionResult.retryable("provider_error", safeDetail, null);
        }
        if (status == 401) {
            return SubmissionResult.retryable("provider_auth_failed", "telegram rejected the bot token", null);
        }
        if (status == 403) {
            return SubmissionResult.permanent("recipient_blocked", safeDetail);
        }
        if (status == 400 && description != null && description.toLowerCase().contains("chat not found")) {
            return SubmissionResult.permanent("recipient_not_found", safeDetail);
        }
        if (status == 200) {
            return SubmissionResult.unknown("malformed_response", safeDetail);
        }
        return SubmissionResult.permanent("rejected", safeDetail);
    }

    private static String truncate(String s) {
        return s.length() <= 200 ? s : s.substring(0, 200);
    }
}
