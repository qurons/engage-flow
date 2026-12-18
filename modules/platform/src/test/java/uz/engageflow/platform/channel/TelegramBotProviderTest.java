package uz.engageflow.platform.channel;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.platform.channel.telegram.TelegramBotProvider;
import uz.engageflow.platform.messaging.Channel;
import uz.engageflow.platform.messaging.provider.OutboundMessage;
import uz.engageflow.platform.messaging.provider.ProviderAccount;
import uz.engageflow.platform.messaging.provider.SecretResolver;
import uz.engageflow.platform.messaging.provider.SubmissionResult;
import uz.engageflow.platform.messaging.provider.SubmissionResult.Outcome;

/** Exercises the adapter against a local stub of the Bot API. */
class TelegramBotProviderTest {

    private HttpServer server;
    private final AtomicReference<Integer> status = new AtomicReference<>(200);
    private final AtomicReference<String> response = new AtomicReference<>();
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<Long> delayMs = new AtomicReference<>(0L);
    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            lastPath.set(exchange.getRequestURI().getPath());
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMs.get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private TelegramBotProvider provider(String defaultToken) {
        MockEnvironment env = new MockEnvironment().withProperty("engageflow.secrets.tg-tenant", "tenant-token");
        return new TelegramBotProvider(json, new SecretResolver(env),
                "http://127.0.0.1:" + server.getAddress().getPort(), defaultToken,
                Duration.ofSeconds(2), Duration.ofMillis(500));
    }

    private static OutboundMessage message() {
        return new OutboundMessage(UUID.randomUUID(), UUID.randomUUID(), 1, "123456789", "Salom!", "msg_x-1");
    }

    private SubmissionResult send(int code, String body, String token, ProviderAccount account) {
        status.set(code);
        response.set(body);
        return provider(token).submit(message(), account);
    }

    @Test
    void acceptedMessageUsesChatAndMessageIdAndTenantSecret() throws Exception {
        ProviderAccount account = new ProviderAccount(UUID.randomUUID(), UUID.randomUUID(), Channel.TELEGRAM,
                TelegramBotProvider.NAME, "tg-tenant", Map.of());
        SubmissionResult r = send(200, "{\"ok\":true,\"result\":{\"message_id\":42}}", "", account);
        assertThat(r.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(r.providerMessageId()).isEqualTo("123456789:42");
        assertThat(lastPath.get()).isEqualTo("/bottenant-token/sendMessage");
        assertThat(json.readTree(lastBody.get()).get("chat_id").asString()).isEqualTo("123456789");
    }

    @Test
    void rateLimitIsRetryableWithRetryAfter() {
        SubmissionResult r = send(429,
                "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests\",\"parameters\":{\"retry_after\":7}}",
                "platform-token", null);
        assertThat(r.outcome()).isEqualTo(Outcome.RETRYABLE);
        assertThat(r.retryAfter()).isEqualTo(Duration.ofSeconds(7));
        assertThat(lastPath.get()).isEqualTo("/botplatform-token/sendMessage");
    }

    @Test
    void blockedBotIsPermanent() {
        SubmissionResult r = send(403, "{\"ok\":false,\"error_code\":403,\"description\":\"Forbidden: bot was blocked by the user\"}",
                "t", null);
        assertThat(r.outcome()).isEqualTo(Outcome.PERMANENT);
        assertThat(r.errorCode()).isEqualTo("recipient_blocked");
    }

    @Test
    void unknownChatIsPermanent() {
        SubmissionResult r = send(400, "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: chat not found\"}",
                "t", null);
        assertThat(r.outcome()).isEqualTo(Outcome.PERMANENT);
        assertThat(r.errorCode()).isEqualTo("recipient_not_found");
    }

    @Test
    void serverErrorsAreRetryable() {
        assertThat(send(502, "<html>bad gateway</html>", "t", null).outcome()).isEqualTo(Outcome.RETRYABLE);
    }

    @Test
    void readTimeoutIsUnknownNotRetried() {
        delayMs.set(1500L);
        assertThat(send(200, "{\"ok\":true,\"result\":{\"message_id\":1}}", "t", null).outcome())
                .isEqualTo(Outcome.UNKNOWN);
    }

    @Test
    void connectionRefusedIsRetryable() {
        int port = server.getAddress().getPort();
        server.stop(0);
        TelegramBotProvider p = new TelegramBotProvider(json, new SecretResolver(new MockEnvironment()),
                "http://127.0.0.1:" + port, "t", Duration.ofSeconds(1), Duration.ofSeconds(1));
        assertThat(p.submit(message(), null).outcome()).isEqualTo(Outcome.RETRYABLE);
    }

    @Test
    void missingTokenIsRetryableAndSendsNothing() {
        response.set("{}");
        SubmissionResult r = provider("").submit(message(), null);
        assertThat(r.outcome()).isEqualTo(Outcome.RETRYABLE);
        assertThat(r.errorCode()).isEqualTo("provider_not_configured");
        assertThat(lastPath.get()).isNull();
    }

    @Test
    void errorDetailsNeverContainTheToken() {
        SubmissionResult r = send(401, "{\"ok\":false,\"error_code\":401,\"description\":\"Unauthorized\"}",
                "secret-token-123", null);
        assertThat(r.outcome()).isEqualTo(Outcome.RETRYABLE);
        assertThat(String.valueOf(r.errorDetail())).doesNotContain("secret-token-123");
    }
}
