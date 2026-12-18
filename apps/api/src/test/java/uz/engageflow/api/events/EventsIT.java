package uz.engageflow.api.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import uz.engageflow.api.support.ApiTestBase;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.channel.sms.SandboxSmsProvider;

/** POST /v1/events, GET /v1/messages/{id} and the provider receipt webhook over real HTTP. */
@TestPropertySource(properties = {
        "engageflow.channels.sandbox-sms.webhook-secret=it-hook-secret",
        "engageflow.messaging.default-provider.sms=sandbox_sms"})
class EventsIT extends ApiTestBase {

    @Autowired
    JdbcClient jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    String org;
    As owner;
    String eventsKey;

    @BeforeEach
    void setUp() {
        TestUser user = newUser("ev");
        org = newOrganization(user);
        owner = user.in(org);
        eventsKey = newApiKey(owner, "events:write", "customers:read", "customers:write", "messages:read");
    }

    private Res post(String path, String bearer, String idempotencyKey, String body, String... extraHeaders) {
        try {
            List<String> headers = new ArrayList<>(List.of("Content-Type", "application/json"));
            if (bearer != null) {
                headers.addAll(List.of("Authorization", "Bearer " + bearer));
            }
            if (idempotencyKey != null) {
                headers.addAll(List.of("Idempotency-Key", idempotencyKey));
            }
            headers.addAll(List.of(extraHeaders));
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .headers(headers.toArray(String[]::new))
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            JsonNode node = response.body().isBlank() ? json.createObjectNode() : json.readTree(response.body());
            return new Res(response.statusCode(), node, response);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String event(String name, String customer, String orderId) {
        return """
                {"event_name":"%s","external_customer_id":"%s","occurred_at":"2026-12-18T10:00:00Z",
                 "properties":{"order_id":"%s","amount":250000,"currency":"UZS"}}
                """.formatted(name, customer, orderId);
    }

    private int eventCount(String key) {
        return jdbc.sql("SELECT count(*) FROM events e JOIN organizations o ON o.id = e.tenant_id "
                        + "WHERE e.event_key = :k AND e.tenant_id = :t")
                .param("k", key).param("t", PublicIds.parse("org", org)).query(Integer.class).single();
    }

    @Test
    void acceptsEventWith202AndReplaysSameKeyWithoutSecondEvent() {
        call("POST", "/v1/customers", As.key(eventsKey), Map.of("external_id", "customer-1001", "phone", "+998901234567"));
        String key = "order-created-" + UUID.randomUUID();

        Res first = post("/v1/events", eventsKey, key, event("order.created", "customer-1001", "ORD-1001"));
        assertThat(first.status()).isEqualTo(202);
        assertThat(first.data().get("id").asString()).startsWith("evt_");
        assertThat(first.data().get("status").asString()).isEqualTo("accepted");
        assertThat(first.raw().headers().firstValue(EventsController.REPLAY_HEADER)).hasValue("false");

        // Same body, different property order: still a replay.
        Res replay = post("/v1/events", eventsKey, key, """
                {"properties":{"currency":"UZS","amount":250000,"order_id":"ORD-1001"},
                 "occurred_at":"2026-12-18T10:00:00Z","external_customer_id":"customer-1001","event_name":"order.created"}
                """);
        assertThat(replay.status()).isEqualTo(202);
        assertThat(replay.data().get("id").asString()).isEqualTo(first.data().get("id").asString());
        assertThat(replay.raw().headers().firstValue(EventsController.REPLAY_HEADER)).hasValue("true");
        assertThat(eventCount(key)).isEqualTo(1);

        UUID eventId = PublicIds.parse("evt", first.data().get("id").asString());
        UUID customerId = jdbc.sql("SELECT customer_id FROM events WHERE id = :id").param("id", eventId)
                .query(UUID.class).single();
        assertThat(customerId).isNotNull();
        String occurred = jdbc.sql("SELECT to_char(occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI') FROM events WHERE id = :id")
                .param("id", eventId).query(String.class).single();
        assertThat(occurred).isEqualTo("2026-12-18 10:00");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_events WHERE aggregate_id = :id AND event_type = 'event.accepted'")
                .param("id", eventId).query(Integer.class).single()).isEqualTo(1);

        Res listed = call("GET", "/v1/events?event_name=order.created&limit=10", As.key(eventsKey));
        assertThat(listed.status()).isEqualTo(200);
        assertThat(listed.data().get(0).get("id").asString()).isEqualTo(first.data().get("id").asString());
        assertThat(listed.data().get(0).get("properties").get("order_id").asString()).isEqualTo("ORD-1001");
    }

    @Test
    void sameKeyWithDifferentBodyIsConflict() {
        String key = "k-" + UUID.randomUUID();
        assertThat(post("/v1/events", eventsKey, key, event("order.created", "c1", "A")).status()).isEqualTo(202);
        Res conflict = post("/v1/events", eventsKey, key, event("order.created", "c1", "B"));
        assertThat(conflict.status()).isEqualTo(409);
        assertThat(conflict.errorCode()).isEqualTo("IDEMPOTENCY_CONFLICT");
    }

    @Test
    void sameEventIdUnderAnotherKeyIsDeduplicated() {
        String body = """
                {"event_id":"evt-client-%s","event_name":"order.paid","occurred_at":"2026-12-18T10:00:00Z"}
                """.formatted(UUID.randomUUID());
        Res a = post("/v1/events", eventsKey, "k1-" + UUID.randomUUID(), body);
        Res b = post("/v1/events", eventsKey, "k2-" + UUID.randomUUID(), body);
        assertThat(b.status()).isEqualTo(202);
        assertThat(b.data().get("duplicate").asBoolean()).isTrue();
        assertThat(b.data().get("id").asString()).isEqualTo(a.data().get("id").asString());
    }

    @Test
    void concurrentRequestsWithOneKeyCreateOneEvent() throws Exception {
        String key = "race-" + UUID.randomUUID();
        String body = event("order.created", "c-race", "R1");
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<Res>> jobs = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                jobs.add(() -> post("/v1/events", eventsKey, key, body));
            }
            for (Future<Res> f : pool.invokeAll(jobs)) {
                assertThat(f.get().status()).isEqualTo(202);
            }
        } finally {
            pool.shutdown();
        }
        assertThat(eventCount(key)).isEqualTo(1);
    }

    @Test
    void validationErrorsAreStructured() {
        Res missingKey = post("/v1/events", eventsKey, null, event("order.created", "c", "x"));
        assertThat(missingKey.status()).isEqualTo(400);
        assertThat(missingKey.body().toString()).contains("\"field\":\"Idempotency-Key\"");

        Res bad = post("/v1/events", eventsKey, "k-" + UUID.randomUUID(),
                "{\"event_name\":\"Order Created\",\"occurred_at\":\"yesterday\"}");
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.errorCode()).isEqualTo("VALIDATION_ERROR");
        assertThat(bad.body().toString()).contains("occurred_at");

        Res noName = post("/v1/events", eventsKey, "k-" + UUID.randomUUID(), "{\"occurred_at\":\"2026-12-18T10:00:00Z\"}");
        assertThat(noName.body().toString()).contains("{\"field\":\"event_name\",\"reason\":\"required\"}");

        Res future = post("/v1/events", eventsKey, "k-" + UUID.randomUUID(),
                "{\"event_name\":\"a.b\",\"occurred_at\":\"2099-01-01T00:00:00Z\"}");
        assertThat(future.body().toString()).contains("in_future");
    }

    @Test
    void keyWithoutEventsScopeAndAnonymousCallsAreRejected() {
        String readOnly = newApiKey(owner, "customers:read");
        Res denied = post("/v1/events", readOnly, "k-" + UUID.randomUUID(), event("a.b", "c", "x"));
        assertThat(denied.status()).isEqualTo(403);
        assertThat(denied.errorCode()).isEqualTo("PERMISSION_DENIED");

        Res anonymous = post("/v1/events", null, "k-" + UUID.randomUUID(), event("a.b", "c", "x"));
        assertThat(anonymous.status()).isEqualTo(401);
    }

    @Test
    void idempotencyKeysAreScopedPerTenant() {
        TestUser other = newUser("ev2");
        String otherOrg = newOrganization(other);
        String otherKey = newApiKey(other.in(otherOrg), "events:write");
        String key = "shared-" + UUID.randomUUID();
        Res a = post("/v1/events", eventsKey, key, event("order.created", "c", "1"));
        Res b = post("/v1/events", otherKey, key, event("order.created", "c", "2"));
        assertThat(a.status()).isEqualTo(202);
        assertThat(b.status()).isEqualTo(202);
        assertThat(b.data().get("id").asString()).isNotEqualTo(a.data().get("id").asString());
    }

    @Test
    void messageStatusIsTenantScopedAndHidesRecipient() {
        Res customer = call("POST", "/v1/customers", As.key(eventsKey),
                Map.of("external_id", "m-" + UUID.randomUUID(), "phone", "+998901234599"));
        UUID tenant = PublicIds.parse("org", org);
        UUID customerId = PublicIds.parse("cus", customer.data().get("id").asString());
        UUID messageId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO messages (id, tenant_id, customer_id, channel, purpose, status, idempotency_key, recipient, body)
                VALUES (:id, :t, :c, 'sms', 'transactional', 'ACCEPTED_BY_PROVIDER', :k, '+998901234599', 'Salom')
                """)
                .param("id", messageId).param("t", tenant).param("c", customerId).param("k", "k-" + messageId).update();

        String publicId = PublicIds.format("msg", messageId);
        Res mine = call("GET", "/v1/messages/" + publicId, As.key(eventsKey));
        assertThat(mine.status()).isEqualTo(200);
        assertThat(mine.data().get("status").asString()).isEqualTo("ACCEPTED_BY_PROVIDER");
        assertThat(mine.data().get("recipient_masked").asString()).isEqualTo("+99890*****99");
        assertThat(mine.body().toString()).doesNotContain("+998901234599");

        Res list = call("GET", "/v1/messages?customer_id=" + customer.data().get("id").asString(), As.key(eventsKey));
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.data().size()).isEqualTo(1);
        assertThat(list.data().get(0).get("id").asString()).isEqualTo(publicId);

        TestUser other = newUser("spy");
        String otherOrg = newOrganization(other);
        String spyKey = newApiKey(other.in(otherOrg), "messages:read");
        Res theirs = call("GET", "/v1/messages/" + publicId, As.key(spyKey));
        assertThat(theirs.status()).isEqualTo(404);
    }

    @Test
    void receiptWebhookChecksSignatureAndDedupsReplays() {
        String body = "{\"receipt_id\":\"r-" + UUID.randomUUID() + "\",\"message_id\":\"sbx-unknown\",\"status\":\"delivered\"}";
        String sig = HexFormat.of().formatHex(SandboxSmsProvider.hmac("it-hook-secret", body.getBytes(StandardCharsets.UTF_8)));

        Res forged = post("/webhooks/providers/sandbox_sms", null, null, body, "X-Sandbox-Signature", "00ff");
        assertThat(forged.status()).isEqualTo(401);

        Res first = post("/webhooks/providers/sandbox_sms", null, null, body, "X-Sandbox-Signature", sig);
        assertThat(first.status()).isEqualTo(200);
        assertThat(first.data().get("unmatched").asInt()).isEqualTo(1);

        Res replay = post("/webhooks/providers/sandbox_sms", null, null, body, "X-Sandbox-Signature", sig);
        assertThat(replay.data().get("duplicates").asInt()).isEqualTo(1);

        Res unknownProvider = post("/webhooks/providers/nope", null, null, body);
        assertThat(unknownProvider.status()).isEqualTo(404);
        Res telegram = post("/webhooks/providers/telegram_bot", null, null, body);
        assertThat(telegram.status()).isEqualTo(404);
    }
}
